package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideoPlan.Audio;
import com.flowcortex.workflow.api.ComposedVideoPlan.Scene;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ComposedVideoServiceTest {

    private static final String MODEL = "nano-banana-2-lite";
    private static final UUID PHOTO = UUID.randomUUID();
    /** Voice 7, one picture 40, two motions 1 each, join 2. */
    private static final long TOTAL = 51;

    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository runSteps = mock(RunStepRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final RunStartGuards guards = mock(RunStartGuards.class);
    private final RunCreation creation = mock(RunCreation.class);
    private final UUID owner = UUID.randomUUID();
    private final ComposedVideoPlan plan = ComposedVideoPlan.of("Quán", Audio.VOICE_FEMALE,
            List.of(new Scene("một", null, "a cafe"), new Scene("hai", PHOTO, null)));

    @BeforeEach
    void pricesAndEngine() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(credits.stepPrices(any())).thenReturn(
                Map.of("generate_speech", 7L, "image.gen", 40L, "still", 1L, "concat_video", 2L));
    }

    private ComposedVideoService service(boolean enabled, boolean workflowEnabled, String model) {
        StepExecutorRegistry registry = new StepExecutorRegistry(mediaJobs, Clock.systemUTC());
        return new ComposedVideoService(runs, runSteps, registry, mediaJobs, RunViewFactsFactories.insightOff(),
                guards, creation, new StepPricer(credits, registry, null, LlmTextProperties.DEFAULTS), enabled,
                workflowEnabled, model);
    }

    private ComposedVideoService service() {
        return service(true, true, MODEL);
    }

    @Test
    void theQuoteListsEveryStepAndItsTotalIsTheirSum() {
        WorkflowEstimateView quote = service().quote(owner, plan);

        assertThat(quote.complete()).isTrue();
        assertThat(quote.steps()).extracting(WorkflowEstimateView.Line::type)
                .containsExactly("generate_speech", "image.gen", "still", "still", "concat_video");
        assertThat(quote.totalCredits()).isEqualTo(TOTAL)
                .isEqualTo(quote.steps().stream().mapToLong(WorkflowEstimateView.Line::credits).sum());
    }

    @Test
    void theQuoteReadsNoUploadAndCreatesNothing() {
        service().quote(owner, plan);

        verify(mediaJobs, never()).resolveImageUploads(any(), any(), any());
        verify(mediaJobs, never()).copyRunInputs(any(), any());
        verifyNoInteractions(creation, guards, runs);
    }

    @Test
    void anUnpricedStepMakesTheQuoteIncompleteAndTheStartRefused() {
        when(credits.stepPrices(any())).thenReturn(Map.of("generate_speech", 7L, "still", 1L, "concat_video", 2L));

        assertThat(service().quote(owner, plan).complete()).isFalse();
        assertPriceRefused(TOTAL - 40);
    }

    @Test
    void availableOnlyWithAllThreeSwitchesOn() {
        assertThat(service().available()).isTrue();
        assertThat(service(false, true, MODEL).available()).isFalse();
        assertThat(service(true, false, MODEL).available()).isFalse();
        when(mediaJobs.isEnabled()).thenReturn(false);
        assertThat(service().available()).isFalse();
    }

    @Test
    void theSwitchesAnswer503ToQuoteAndStart() {
        assertUnavailable(service(false, true, MODEL));
        assertUnavailable(service(true, false, MODEL));
        when(mediaJobs.isEnabled()).thenReturn(false);
        assertUnavailable(service());
        verifyNoInteractions(creation, guards, runs);
    }

    @Test
    void aModelThatIsUnknownStopsTheStartupOnlyWhileTheSwitchIsOn() {
        assertThatThrownBy(() -> service(true, true, "no-such-model")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no-such-model");
        assertThat(service(false, true, "no-such-model")).isNotNull();
    }

    @Test
    void theStartChecksThePriceThenTheGuardsThenCopiesThenCreates() {
        MediaAssetInput upload = new MediaAssetInput(UUID.randomUUID(),
                new MediaJobInput("image_1", "uploads", "u/1"));
        MediaAssetInput copy = new MediaAssetInput(upload.assetId(),
                new MediaJobInput("image_1", "media", "runs/r/inputs/image_1"));
        when(mediaJobs.resolveImageUploads(UploadPurpose.RUN_INPUT, owner, List.of(PHOTO)))
                .thenReturn(List.of(upload));
        when(mediaJobs.copyRunInputs(any(), any())).thenReturn(List.of(copy));

        service().start(owner, plan, TOTAL, true, "key-1");

        InOrder order = inOrder(runs, credits, guards, mediaJobs, creation);
        order.verify(runs).findByOwnerIdAndRequestKey(owner, "key-1");
        order.verify(credits).stepPrices(any());
        order.verify(guards).check(any(), any(), any(), any());
        order.verify(mediaJobs).resolveImageUploads(UploadPurpose.RUN_INPUT, owner, List.of(PHOTO));
        order.verify(mediaJobs).copyRunInputs(any(), any());
        ArgumentCaptor<RunCreation.NewRun> created = ArgumentCaptor.forClass(RunCreation.NewRun.class);
        order.verify(creation).create(created.capture());
        assertThat(created.getValue().workflowId()).isEqualTo(ComposedVideoWorkflow.ID);
        assertThat(created.getValue().title()).isEqualTo("Quán");
        assertThat(created.getValue().requestKey()).isEqualTo("key-1");
        assertThat(created.getValue().copies()).containsExactly(copy);
        assertThat(created.getValue().steps()).hasSize(5);
    }

    @Test
    void aChangedPriceIsRefusedBeforeAnyGuardCopyOrRun() {
        assertPriceRefused(TOTAL - 1);
    }

    @Test
    void aRefusingGuardLeavesNothingCopiedOrCreated() {
        doThrow(new IllegalStateException("no credits")).when(guards).check(any(), any(), any(), any());

        assertThatThrownBy(() -> service().start(owner, plan, TOTAL, false, "key-1")).hasMessage("no credits");

        verify(mediaJobs, never()).resolveImageUploads(any(), any(), any());
        verifyNoInteractions(creation);
    }

    @Test
    void aKnownRequestKeyAnswersItsRunWithoutGuardCopyOrRun() {
        WorkflowRun earlier = earlierRun();
        when(runs.findByOwnerIdAndRequestKey(owner, "key-1")).thenReturn(Optional.of(earlier));

        RunView view = service().start(owner, plan, TOTAL, false, "key-1");

        assertThat(view.id()).isEqualTo(earlier.getId());
        verifyNoInteractions(guards, creation, credits);
        verify(mediaJobs, never()).resolveImageUploads(any(), any(), any());
    }

    @Test
    void aStartThatLosesTheRaceAnswersTheWinnersRun() {
        WorkflowRun winner = earlierRun();
        when(runs.findByOwnerIdAndRequestKey(owner, "key-1")).thenReturn(Optional.empty(), Optional.of(winner));
        when(creation.create(any())).thenThrow(new DataIntegrityViolationException("request key taken"));

        assertThat(service().start(owner, plan, TOTAL, false, "key-1").id()).isEqualTo(winner.getId());
    }

    @Test
    void aDoublePressThatFindsTheBalanceSpentByTheFirstAnswersTheFirstRun() {
        WorkflowRun first = earlierRun();
        when(runs.findByOwnerIdAndRequestKey(owner, "key-1")).thenReturn(Optional.empty(), Optional.of(first));
        doThrow(new InsufficientCreditsException(0, TOTAL)).when(guards).check(any(), any(), any(), any());

        assertThat(service().start(owner, plan, TOTAL, false, "key-1").id()).isEqualTo(first.getId());
        verifyNoInteractions(creation);
    }

    @Test
    void aStartTheMemberCannotPayForStaysRefused() {
        doThrow(new InsufficientCreditsException(0, TOTAL)).when(guards).check(any(), any(), any(), any());

        assertThatThrownBy(() -> service().start(owner, plan, TOTAL, false, "key-1"))
                .isInstanceOf(InsufficientCreditsException.class);
        verifyNoInteractions(creation);
    }

    private WorkflowRun earlierRun() {
        return new WorkflowRun(UUID.randomUUID(), ComposedVideoWorkflow.ID, owner, "{}", Instant.now());
    }

    private void assertPriceRefused(long agreed) {
        assertThatThrownBy(() -> service().start(owner, plan, agreed, false, "key-1"))
                .isInstanceOfSatisfying(ConflictException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("COMPOSED_VIDEO_PRICE_CHANGED"));
        verifyNoInteractions(guards, creation);
        verify(mediaJobs, never()).resolveImageUploads(any(), any(), any());
    }

    private void assertUnavailable(ComposedVideoService service) {
        for (Runnable call : List.<Runnable>of(() -> service.quote(owner, plan),
                () -> service.start(owner, plan, TOTAL, false, "key-1"))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
                    refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        }
    }
}

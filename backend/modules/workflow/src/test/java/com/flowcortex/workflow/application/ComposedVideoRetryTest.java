package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaLimits;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepOutputVersionRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** What a retried composed run stores on its steps, and who may retry it as a new run. */
class ComposedVideoRetryTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final String PHOTO_MOTION = "{\"durationSec\":3.0,\"motion\":\"zoom_out\",\"runInput\":\"image_2\"}";
    private static final String GENERATED_MOTION = "{\"durationSec\":3.0,\"motion\":\"zoom_in\",\"outputInputs\":"
            + "[{\"stepOrder\":1,\"outputName\":\"image-1.png\",\"inputKey\":\"image\",\"optional\":true}]}";

    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository runSteps = mock(RunStepRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final UUID owner = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private RunResumption resumption;

    /** A failed run of a picture, its motion, a photo motion and the join, whose step {@code failed} failed. */
    private List<RunStep> givenFailedRun(UUID workflowId, int failed) {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(mediaJobs.providerLimits(anyString()))
                .thenReturn(new MediaLimits(Duration.ofMinutes(5), Duration.ofMinutes(2), 1000L));
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.runInputsStored(any())).thenReturn(true);
        List<MediaAssetInput> photos = List.of(photo("image_1"), photo("image_2"));
        when(mediaJobs.boundRunInputs(runId)).thenReturn(photos);
        when(mediaJobs.copyRunInputs(any(), any())).thenAnswer(call -> call.getArgument(1));

        WorkflowRun run = new WorkflowRun(runId, workflowId, owner, "{}", NOW);
        String[][] definitions = {
            {"echo", null},
            {"still", GENERATED_MOTION},
            {"still", PHOTO_MOTION},
            {"concat_video", "{\"aspectRatio\":\"9:16\"}"}};
        List<RunStep> steps = new ArrayList<>();
        for (int index = 0; index < definitions.length; index++) {
            RunStep step = new RunStep(UUID.randomUUID(), runId, (short) (index + 1), definitions[index][0], null,
                    definitions[index][1], null);
            if (index < failed) {
                step.markRunning(NOW);
                if (index < failed - 1) {
                    step.markCompleted("resolved", "out", NOW);
                } else {
                    step.markError("resolved", "store_unavailable", "boom", NOW);
                }
            }
            steps.add(step);
        }
        run.rename("Quán");
        run.markError("boom", NOW);
        when(runs.findByIdAndOwnerId(runId, owner)).thenReturn(Optional.of(run));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(steps);
        when(runSteps.reArm(any(), any(), anyShort(), any())).thenReturn(1);
        when(runs.reopen(any(), any())).thenReturn(1);
        when(runs.save(any())).thenAnswer(call -> call.getArgument(0));
        when(runSteps.saveAll(any())).thenAnswer(call -> call.getArgument(0));

        resumption = new RunResumption(workflows, runs, runSteps, mock(RunStepOutputVersionRepository.class),
                new StepExecutorRegistry(mediaJobs, Clock.systemUTC()), mediaJobs,
                new TransactionTemplate(transactionManager), mock(RunUpdates.class), mock(RunStartGuards.class),
                mock(ApplicationEventPublisher.class), RunViewFactsFactories.insightOff(),
                mock(DeliveryRepeats.class), true);
        return steps;
    }

    private MediaAssetInput photo(String key) {
        return new MediaAssetInput(UUID.randomUUID(),
                new MediaJobInput(key, "flowcortex-media", "runs/" + runId + "/inputs/" + key));
    }

    private String reArmedInput(RunStep step) {
        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(runSteps).reArm(eq(step.getId()), eq(runId), anyShort(), input.capture());
        return input.getValue();
    }

    @Test
    void retryOfAPhotoScenesMotionRestoresThatPhotoOnly() {
        List<RunStep> steps = givenFailedRun(ComposedVideoWorkflow.ID, 3);

        resumption.retryStep(owner, runId, steps.get(2).getId(), false);

        assertThat(reArmedInput(steps.get(2))).contains("\"key\":\"image\"", "/inputs/image_2")
                .doesNotContain("/inputs/image_1");
    }

    @Test
    void retryOfAGeneratedScenesMotionRestoresNoPhoto() {
        List<RunStep> steps = givenFailedRun(ComposedVideoWorkflow.ID, 2);

        resumption.retryStep(owner, runId, steps.get(1).getId(), false);

        assertThat(reArmedInput(steps.get(1))).isNull();
    }

    @Test
    void theOwnerRetriesAComposedRunAsANewRunThoughItsWorkflowIsInvisible() {
        givenFailedRun(ComposedVideoWorkflow.ID, 2);

        resumption.retryRun(owner, runId, 1, false, false);

        ArgumentCaptor<List<RunStep>> saved = ArgumentCaptor.forClass(List.class);
        verify(runSteps).saveAll(saved.capture());
        assertThat(saved.getValue().get(0).getInput()).isNull();
        assertThat(saved.getValue().get(1).getInput()).isNull();
        assertThat(saved.getValue().get(2).getInput()).contains("\"key\":\"image\"", "/inputs/image_2")
                .doesNotContain("/inputs/image_1");
        assertThat(saved.getValue().get(3).getInput()).isNull();
        ArgumentCaptor<WorkflowRun> created = ArgumentCaptor.forClass(WorkflowRun.class);
        verify(runs).save(created.capture());
        assertThat(created.getValue().getTitle()).isEqualTo("Quán");
        verifyNoInteractions(workflows);
    }

    @Test
    void anotherMemberCannotRetryAComposedRun() {
        givenFailedRun(ComposedVideoWorkflow.ID, 2);

        assertThatThrownBy(() -> resumption.retryRun(UUID.randomUUID(), runId, 1, false, false))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void aNormalWorkflowThatIsNoLongerVisibleIsStillNotFound() {
        givenFailedRun(UUID.randomUUID(), 2);

        assertThatThrownBy(() -> resumption.retryRun(owner, runId, 1, false, false))
                .isInstanceOf(NotFoundException.class);
    }
}

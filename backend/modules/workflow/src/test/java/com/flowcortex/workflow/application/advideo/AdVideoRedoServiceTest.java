package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.application.RunStartGuards;
import com.flowcortex.workflow.application.RunUpdates;
import com.flowcortex.workflow.application.RunViewFactsFactories;
import com.flowcortex.workflow.application.StepExecutorRegistry;
import com.flowcortex.workflow.domain.AdVideoInput;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.AdVideoInputRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class AdVideoRedoServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");

    private WorkflowRepository workflows;
    private WorkflowRunRepository runs;
    private RunStepRepository runSteps;
    private AdVideoInputRepository productInputs;
    private MediaJobs mediaJobs;
    private StepExecutorRegistry registry;
    private ApplicationEventPublisher events;
    private RunUpdates runUpdates;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        workflows = mock(WorkflowRepository.class);
        runs = mock(WorkflowRunRepository.class);
        runSteps = mock(RunStepRepository.class);
        productInputs = mock(AdVideoInputRepository.class);
        mediaJobs = mock(MediaJobs.class);
        when(mediaJobs.isEnabled()).thenReturn(true);
        registry = new StepExecutorRegistry(mediaJobs, Clock.systemUTC());
        events = mock(ApplicationEventPublisher.class);
        runUpdates = mock(RunUpdates.class);
        transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    }

    @SuppressWarnings("unchecked")
    private AdVideoRedoService service(boolean enabled, boolean workflowEnabled) {
        ObjectProvider<Tracer> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenReturn(Tracer.NOOP);
        return new AdVideoRedoService(workflows, runs, runSteps, productInputs, mediaJobs, registry,
                events, runUpdates, transactions, new RunStartGuards(List.of()), provider,
                RunViewFactsFactories.insightOff(), enabled, workflowEnabled);
    }

    @Test
    void validatesFeatureFlagsMediaRunWorkflowAndCopyFailures() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        assertThatThrownBy(() -> service(false, true).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> service(true, false).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(LocalizedStatusException.class);

        when(mediaJobs.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> service(true, true).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(LocalizedStatusException.class);

        when(mediaJobs.isEnabled()).thenReturn(true);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service(true, true).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(NotFoundException.class);

        WorkflowRun original = new WorkflowRun(runId, AdVideoWorkflow.ID, ownerId, "{}", NOW);
        original.markCompleted(NOW);
        RunStep s1 = completed(runId, 1, "generate_script", null);
        RunStep s5 = completed(runId, 5, "generate_video", null);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(original));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(s1, s5));
        when(workflows.findVisibleTo(AdVideoWorkflow.ID, ownerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service(true, true).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(NotFoundException.class);

        Workflow wf = new Workflow(AdVideoWorkflow.ID, Workflow.SYSTEM_OWNER_ID, "Ad Video", true);
        when(workflows.findVisibleTo(AdVideoWorkflow.ID, ownerId)).thenReturn(Optional.of(wf));
        MediaAssetInput asset = new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("image_1", "b", "k"));
        when(mediaJobs.boundRunInputs(runId)).thenReturn(List.of(asset));
        when(mediaJobs.copyRunInputs(any(), eq(List.of(asset))))
                .thenThrow(new UploadRejectedException("file", new LocalizedMessage("media.gone")));
        assertThatThrownBy(() -> service(true, true).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(ConflictException.class);

        RunStep s3 = new RunStep(UUID.randomUUID(), runId, (short) 3, "generate_speech");
        s3.markRunning(NOW);
        s3.markCompleted(null, "{}", NOW,
                "[{\"name\":\"speech.wav\",\"bucket\":\"b\",\"objectKey\":\"k\",\"mime\":\"audio/wav\",\"bytes\":5}]");
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(s3, s5));
        when(mediaJobs.boundRunInputs(runId)).thenReturn(List.of());
        when(mediaJobs.copyStepOutputs(eq(runId), any(), eq(3), any()))
                .thenThrow(new UploadRejectedException("file", new LocalizedMessage("media.gone")));
        assertThatThrownBy(() -> service(true, true).redoSteps(runId, ownerId, List.of(5), null, false))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void redoCopiesProductInputEditedReusedStepAndSkipsRegisteringLocalOutputs() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        WorkflowRun original = new WorkflowRun(runId, AdVideoWorkflow.ID, ownerId, "{}", NOW);
        original.markCompleted(NOW);
        RunStep editedLocal = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                "orig", "[{\"name\":\"a.txt\",\"bucket\":\"b\",\"objectKey\":\"k\",\"mime\":\"text/plain\",\"bytes\":1}]",
                NOW, NOW, "edited", NOW, BigDecimal.ONE, 1);
        RunStep video = completed(runId, 5, "generate_video", "{\"referenceImage\":\"image_1\"}");
        RunStep render = completed(runId, 7, "render_video", null);

        Workflow wf = new Workflow(AdVideoWorkflow.ID, Workflow.SYSTEM_OWNER_ID, "Ad Video", true);
        MediaAssetInput img = new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("image_1", "b", "k1"));
        MediaAssetInput mc = new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("mc", "b", "k2"));
        MediaOutput copiedLocal = new MediaOutput("a.txt", "b", "k-new", "text/plain", 1L, null);
        AdVideoInput origInput = new AdVideoInput(runId, "Cup", "Desc", null, null, null, "9:16", NOW);

        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(original));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(editedLocal, video, render));
        when(workflows.findVisibleTo(AdVideoWorkflow.ID, ownerId)).thenReturn(Optional.of(wf));
        when(mediaJobs.boundRunInputs(runId)).thenReturn(List.of(img, mc));
        when(mediaJobs.copyRunInputs(any(), eq(List.of(img, mc)))).thenReturn(List.of(img, mc));
        when(mediaJobs.copyStepOutputs(eq(runId), any(), eq(1), any())).thenReturn(List.of(copiedLocal));
        when(productInputs.findById(runId)).thenReturn(Optional.of(origInput));
        when(runs.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(runSteps.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        service(true, true).redoSteps(runId, ownerId, List.of(5), "  ", false);

        verify(productInputs).save(any(AdVideoInput.class));
        verify(mediaJobs, never()).registerOutputs(any(), any(), any(), eq(1), eq((short) 1), any());
        ArgumentCaptor<List<RunStep>> captor = ArgumentCaptor.forClass(List.class);
        verify(runSteps).saveAll(captor.capture());
        assertThat(captor.getValue().get(0).getEditSeq()).isEqualTo(1);
        assertThat(captor.getValue().get(1).getInput()).contains("image_1", "mc");
        assertThat(captor.getValue().get(2).getInput()).contains("image_1").doesNotContain("mc");
    }

    private static RunStep completed(UUID runId, int order, String type, String config) {
        RunStep s = new RunStep(UUID.randomUUID(), runId, (short) order, type, null, config, null);
        s.markRunning(NOW);
        s.markCompleted(null, "{}", NOW);
        return s;
    }
}

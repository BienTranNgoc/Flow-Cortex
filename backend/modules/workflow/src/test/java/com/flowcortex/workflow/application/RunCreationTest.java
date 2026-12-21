package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.RunCreation.NewRun;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class RunCreationTest {

    private WorkflowRunRepository runRepository;
    private RunStepRepository stepRepository;
    private ApplicationEventPublisher events;
    private RunUpdates runUpdates;
    private MediaJobs mediaJobs;
    private StepExecutorRegistry registry;
    private RunCreation creation;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        runRepository = mock(WorkflowRunRepository.class);
        stepRepository = mock(RunStepRepository.class);
        events = mock(ApplicationEventPublisher.class);
        runUpdates = mock(RunUpdates.class);
        mediaJobs = mock(MediaJobs.class);
        registry = new StepExecutorRegistry(mediaJobs, Clock.systemUTC());

        ObjectProvider<StepExecutorRegistry> registryProvider = mock(ObjectProvider.class);
        when(registryProvider.getObject()).thenReturn(registry);
        ObjectProvider<Tracer> tracerProvider = mock(ObjectProvider.class);
        when(tracerProvider.getIfAvailable(any())).thenReturn(Tracer.NOOP);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        when(runRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(stepRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        creation = new RunCreation(runRepository, stepRepository, events, runUpdates, registryProvider, mediaJobs,
                txTemplate, tracerProvider, RunViewFactsFactories.insightOff());
    }

    @Test
    void createsStartedRunWithBoundCopiesAndSnapshottedUpload() {
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        WorkflowStep s1 = new WorkflowStep(UUID.randomUUID(), workflowId, (short) 1, "ingest", "ingest_image", null);
        WorkflowStep s2 = new WorkflowStep(UUID.randomUUID(), workflowId, (short) 2, "echo", "echo", "{step:1}");
        List<MediaAssetInput> copies = List.of(new MediaAssetInput(UUID.randomUUID(),
                new MediaJobInput("img", "bucket", "runs/" + runId + "/inputs/a.png")));

        NewRun newRun = NewRun.started(runId, workflowId, ownerId, List.of(s1, s2), "hello", "{}", "[{\"key\":\"img\"}]",
                copies, "req-1");
        RunView view = creation.create(newRun);

        assertThat(view.id()).isEqualTo(runId);
        assertThat(view.steps()).hasSize(2);
        verify(mediaJobs).bindRunInputs(runId, copies);
        verify(runUpdates).touched(runId);
        verify(events).publishEvent(new WorkflowRunStartedEvent(runId));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RunStep>> stepsCaptor = ArgumentCaptor.forClass(List.class);
        verify(stepRepository).saveAll(stepsCaptor.capture());
        assertThat(stepsCaptor.getValue().get(0).getInput()).isEqualTo("[{\"key\":\"img\"}]");
        assertThat(stepsCaptor.getValue().get(1).getInput()).isNull();
    }

    @Test
    void createsChildRunWithoutCopies() {
        UUID workflowId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID parentRunId = UUID.randomUUID();
        UUID parentStepId = UUID.randomUUID();
        WorkflowStep s1 = new WorkflowStep(UUID.randomUUID(), workflowId, (short) 1, "echo", "echo", null);

        NewRun child = NewRun.child(workflowId, ownerId, List.of(s1), "in", "{}", parentRunId, parentStepId,
                (short) 2, (short) 1);
        RunView view = creation.create(child);

        assertThat(view.workflowId()).isEqualTo(workflowId);
        verify(mediaJobs, never()).bindRunInputs(any(), anyList());

        ArgumentCaptor<WorkflowRun> runCaptor = ArgumentCaptor.forClass(WorkflowRun.class);
        verify(runRepository).save(runCaptor.capture());
        assertThat(runCaptor.getValue().getParentRunId()).isEqualTo(parentRunId);
        assertThat(runCaptor.getValue().getParentStepId()).isEqualTo(parentStepId);
        assertThat(runCaptor.getValue().getParentStepAttempt()).isEqualTo((short) 2);
        assertThat(runCaptor.getValue().getCallDepth()).isEqualTo((short) 1);
        verify(events).publishEvent(eq(new WorkflowRunStartedEvent(runCaptor.getValue().getId())));
    }
}

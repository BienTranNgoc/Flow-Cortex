package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.application.ServedDefinitions.ServedSteps;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RunStartPreflightTest {

    private WorkflowRepository workflowRepository;
    private ServedDefinitions servedDefinitions;
    private MediaJobs mediaJobs;
    private RunStartGuards runStartGuards;

    @BeforeEach
    void setUp() {
        workflowRepository = mock(WorkflowRepository.class);
        servedDefinitions = mock(ServedDefinitions.class);
        mediaJobs = mock(MediaJobs.class);
        runStartGuards = mock(RunStartGuards.class);
    }

    private RunStartPreflight preflight(StepExecutorRegistry registry, boolean workflowEnabled) {
        return new RunStartPreflight(workflowRepository, servedDefinitions, registry, mediaJobs, runStartGuards,
                workflowEnabled);
    }

    @Test
    void resolveRejectsDisabledWorkflowAdVideoAndMissingWorkflow() {
        StepExecutorRegistry registry = new StepExecutorRegistry(List.of(new EchoStepExecutor()));
        UUID ownerId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();

        assertThatThrownBy(() -> preflight(registry, false).resolve(ownerId, wfId))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> preflight(registry, true).resolve(ownerId, AdVideoWorkflow.ID))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        when(workflowRepository.findVisibleTo(wfId, ownerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> preflight(registry, true).resolve(ownerId, wfId))
                .isInstanceOf(NotFoundException.class);

        Workflow wf = new Workflow(wfId, ownerId, "Demo", false);
        when(workflowRepository.findVisibleTo(wfId, ownerId)).thenReturn(Optional.of(wf));
        assertThat(preflight(registry, true).resolve(ownerId, wfId)).isSameAs(wf);
    }

    @Test
    void checkStepsRejectsRemoteWhenMediaDisabledAndUnavailableExecutorAndRunsGuards() {
        UUID ownerId = UUID.randomUUID();
        Workflow wf = new Workflow(UUID.randomUUID(), ownerId, "Demo", false);

        StepExecutor remoteExec = stubExecutor("remote_step", StepExecutor.Mode.REMOTE, true);
        StepExecutor downExec = stubExecutor("down_step", StepExecutor.Mode.INLINE, false);
        StepExecutorRegistry registry = new StepExecutorRegistry(List.of(new EchoStepExecutor(), remoteExec, downExec));

        WorkflowStep remoteStep = new WorkflowStep(UUID.randomUUID(), wf.getId(), (short) 1, "r", "remote_step", null);
        ServedSteps remote = new ServedSteps(List.of(remoteStep), null, List.of());
        when(mediaJobs.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> preflight(registry, true).checkSteps(ownerId, wf, remote, false))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        when(mediaJobs.isEnabled()).thenReturn(true);
        List<WorkflowStep> okSteps = preflight(registry, true).checkSteps(ownerId, wf, remote, true);
        assertThat(okSteps).containsExactly(remoteStep);
        verify(runStartGuards).check(eq(ownerId), eq(wf.getId()), eq(List.of(remoteStep)),
                eq(new StartContext(true)));

        WorkflowStep downStep = new WorkflowStep(UUID.randomUUID(), wf.getId(), (short) 1, "d", "down_step", null);
        ServedSteps down = new ServedSteps(List.of(downStep), null, List.of());
        assertThatThrownBy(() -> preflight(registry, true).checkSteps(ownerId, wf, down, false))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private static StepExecutor stubExecutor(String type, StepExecutor.Mode mode, boolean available) {
        return new StepExecutor() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public Mode mode() {
                return mode;
            }

            @Override
            public Duration maxRuntime() {
                return Duration.ofSeconds(10);
            }

            @Override
            public boolean available() {
                return available;
            }

            @Override
            public LocalizedStatusException unavailableRefusal() {
                return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("down"));
            }

            @Override
            public String execute(StepContext context) {
                return context.input();
            }
        };
    }
}

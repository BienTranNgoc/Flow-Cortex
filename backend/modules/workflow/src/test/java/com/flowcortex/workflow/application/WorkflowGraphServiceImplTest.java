package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.WorkflowGraphView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowGraphServiceImplTest {

    @Test
    void projectsVisibleWorkflowGraphOrThrowsNotFound() {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        WorkflowStepRepository steps = mock(WorkflowStepRepository.class);
        StepExecutorRegistry registry = mock(StepExecutorRegistry.class);
        WorkflowGraphServiceImpl service = new WorkflowGraphServiceImpl(workflows, steps, registry);

        UUID callerId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();

        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.graphOf(callerId, workflowId)).isInstanceOf(NotFoundException.class);

        Workflow wf = mock(Workflow.class);
        when(wf.getId()).thenReturn(workflowId);
        WorkflowStep step = mock(WorkflowStep.class);
        when(step.getStepOrder()).thenReturn((short) 1);
        when(step.getName()).thenReturn("Generate");
        when(step.getType()).thenReturn("llm_text");
        when(step.getConfig()).thenReturn(null);

        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(wf));
        when(steps.findByWorkflowIdOrderByStepOrderAsc(workflowId)).thenReturn(List.of(step));
        when(registry.inputPolicy("llm_text", null)).thenReturn(StepExecutor.InputPolicy.RESOLVED);
        when(registry.isRemote("llm_text")).thenReturn(false);

        WorkflowGraphView graph = service.graphOf(callerId, workflowId);
        assertThat(graph.workflowId()).isEqualTo(workflowId);
        assertThat(graph.nodes()).hasSize(1);
    }
}

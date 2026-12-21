package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowEstimateServiceImplTest {

    @Test
    void estimatesVisibleWorkflowOrThrowsNotFound() {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        ServedDefinitions served = mock(ServedDefinitions.class);
        CreditAccounts credits = mock(CreditAccounts.class);
        WorkflowEstimateServiceImpl service = new WorkflowEstimateServiceImpl(workflows, served, credits);

        UUID callerId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();

        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.estimateOf(callerId, workflowId)).isInstanceOf(NotFoundException.class);

        Workflow wf = mock(Workflow.class);
        WorkflowStep step = mock(WorkflowStep.class);
        when(step.getStepOrder()).thenReturn((short) 1);
        when(step.getName()).thenReturn("Summarize");
        when(step.getType()).thenReturn("llm_text");
        when(step.getConfig()).thenReturn(null);

        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(wf));
        when(served.stepsFor(wf, callerId)).thenReturn(List.of(step));
        when(credits.stepPrices(Set.of("llm_text"))).thenReturn(Map.of("llm_text", 5L));

        WorkflowEstimateView view = service.estimateOf(callerId, workflowId);
        assertThat(view.totalCredits()).isEqualTo(5L);
        assertThat(view.steps()).hasSize(1);
    }
}

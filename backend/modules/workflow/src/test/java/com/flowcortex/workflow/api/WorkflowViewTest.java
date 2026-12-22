package com.flowcortex.workflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowViewTest {

    private final WorkflowCostEstimator costs = mock(WorkflowCostEstimator.class);

    private static WorkflowView view(WorkflowStepView... steps) {
        return new WorkflowView(UUID.randomUUID(), UUID.randomUUID(), "Demo", WorkflowVisibility.PRIVATE,
                Instant.EPOCH, Instant.EPOCH, List.of(steps), true, "draft", null, null);
    }

    private static WorkflowStepView step(int order, String type, String config) {
        return new WorkflowStepView(UUID.randomUUID(), order, "s" + order, type, "inline", null, config);
    }

    @Test
    void theShortConstructorLeavesTheWorkflowUnsaved() {
        assertThat(view().bookmarked()).isFalse();
    }

    @Test
    void theEstimatedCostIsWhatTheEstimatorSaysOfTheViewsSteps() {
        WorkflowView view = view(step(1, "echo", null),
                step(2, "iterate", "{\"child\":{\"type\":\"translate\"},\"maxItems\":10}"));
        when(costs.estimatedCredits(view.steps())).thenReturn(1001L);

        assertThat(view.estimatedCredits(costs)).isEqualTo(1001L);
    }

    @Test
    void theEstimatedCostIsNullWhenTheEstimatorHasNone() {
        when(costs.estimatedCredits(any())).thenReturn(null);

        assertThat(view(step(1, "echo", null)).estimatedCredits(costs)).isNull();
    }
}

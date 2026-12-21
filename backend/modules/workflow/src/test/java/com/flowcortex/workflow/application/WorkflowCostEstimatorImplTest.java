package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.WorkflowStepView;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.flowcortex.media.api.MediaJobs;

/** {@link WorkflowCostEstimatorImpl}: the cost a workflow read carries, priced by {@link StepPricer}. */
class WorkflowCostEstimatorImplTest {

    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());
    private final WorkflowCostEstimatorImpl estimator = new WorkflowCostEstimatorImpl(credits,
            new StepPricer(credits, registry, null, LlmTextProperties.DEFAULTS));

    private static WorkflowStepView step(int order, String type, String config) {
        return new WorkflowStepView(UUID.randomUUID(), order, "s" + order, type, "inline", null, config);
    }

    @Test
    void isNullWhileCreditsAreOff() {
        when(credits.enabled()).thenReturn(false);

        assertThat(estimator.estimatedCredits(List.of(step(1, "echo", null)))).isNull();
    }

    @Test
    void anIterateStepIsEstimatedAsItsMaxItemsChildren() {
        when(credits.enabled()).thenReturn(true);
        when(credits.stepPrices(anyCollection())).thenReturn(Map.of("echo", 1L, "iterate", 0L, "translate", 100L));

        Long total = estimator.estimatedCredits(List.of(step(1, "echo", null),
                step(2, "iterate", "{\"child\":{\"type\":\"translate\"},\"maxItems\":10}")));

        assertThat(total).isEqualTo(1001L);
        ArgumentCaptor<Collection<String>> types = ArgumentCaptor.captor();
        verify(credits).stepPrices(types.capture());
        assertThat(types.getValue()).containsExactly("echo", "iterate", "translate");
    }

    @Test
    void anIterateStepWhoseConfigIsHiddenIsEstimatedAsTheTypeAlone() {
        when(credits.enabled()).thenReturn(true);
        when(credits.stepPrices(anyCollection())).thenReturn(Map.of("iterate", 7L));

        Long total = estimator.estimatedCredits(List.of(step(1, "iterate", null)));

        assertThat(total).isEqualTo(7L);
        ArgumentCaptor<Collection<String>> types = ArgumentCaptor.captor();
        verify(credits).stepPrices(types.capture());
        assertThat(types.getValue()).containsExactly("iterate");
    }

    @Test
    void aTypeWithoutAPriceAddsNothingInsteadOfFailingTheRead() {
        when(credits.enabled()).thenReturn(true);
        when(credits.stepPrices(anyCollection())).thenAnswer(call -> {
            Collection<String> asked = call.getArgument(0);
            if (asked.contains("mc")) {
                throw new IllegalStateException("mc has no price");
            }
            return Map.of("echo", 4L);
        });

        Long total = estimator.estimatedCredits(List.of(step(1, "echo", null), step(2, "mc", null)));

        assertThat(total).isEqualTo(4L);
    }
}

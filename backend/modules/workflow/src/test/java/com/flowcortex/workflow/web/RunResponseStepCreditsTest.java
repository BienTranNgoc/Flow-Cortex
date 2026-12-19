package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunStepCredits.StepCredits;
import com.flowcortex.workflow.api.RunStepView;
import com.flowcortex.workflow.api.RunView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link RunResponse#from}: every step carries the numbers the port gives, and null when it gives none. */
class RunResponseStepCreditsTest {

    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final RunStepCredits stepCredits = mock(RunStepCredits.class);
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final RunView run = new RunView(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "running",
            "in", null, Instant.now(), null, List.of(step(first, 1), step(second, 2)));

    private static RunStepView step(UUID id, int order) {
        return new RunStepView(id, order, "echo", "completed", null, null, null, null, null, null, 1, null, 1, null,
                List.of(), "inline");
    }

    @Test
    void eachStepCarriesItsChargedAndEstimatedCredits() {
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRun(run.id())).thenReturn(35L);
        when(stepCredits.forRun(run)).thenReturn(Map.of(first, new StepCredits(25L, 25L),
                second, new StepCredits(10L, null)));

        RunResponse response = RunResponse.from(run, credits, stepCredits);

        assertThat(response.steps().get(0).chargedCredits()).isEqualTo(25L);
        assertThat(response.steps().get(0).estimatedCredits()).isEqualTo(25L);
        assertThat(response.steps().get(1).chargedCredits()).isEqualTo(10L);
        assertThat(response.steps().get(1).estimatedCredits()).isNull();
        assertThat(response.chargedCredits()).isEqualTo(35L);
    }

    @Test
    void whileCreditsAreOffEveryStepCarriesNullForBoth() {
        when(credits.enabled()).thenReturn(false);
        when(stepCredits.forRun(run)).thenReturn(Map.of());

        RunResponse response = RunResponse.from(run, credits, stepCredits);

        assertThat(response.steps()).allSatisfy(step -> {
            assertThat(step.chargedCredits()).isNull();
            assertThat(step.estimatedCredits()).isNull();
        });
        assertThat(response.chargedCredits()).isNull();
    }
}

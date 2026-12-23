package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.billing.api.StartedPlans.StartedPlan;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlanCreditReconcileJobTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final StartedPlans plans = mock(StartedPlans.class);
    private final PlanCredits credits = mock(PlanCredits.class);
    private final PlanCreditReconcileJob job =
            new PlanCreditReconcileJob(plans, credits, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void eachUncreditedPeriodIsGrantedAndOneFailureStopsNoOther() {
        StartedPlan broken = new StartedPlan(UUID.randomUUID(), UUID.randomUUID(), 140_000, null);
        StartedPlan next = new StartedPlan(UUID.randomUUID(), UUID.randomUUID(), 350_000, UUID.randomUUID());
        when(plans.uncredited(NOW.minus(PlanCreditReconcileJob.GRACE), PlanCreditReconcileJob.BATCH_SIZE))
                .thenReturn(List.of(broken, next));
        doThrow(new IllegalStateException("down")).when(credits)
                .grant(broken.paymentId(), broken.userId(), broken.credits(), null);

        assertThatCode(job::run).doesNotThrowAnyException();

        verify(credits).grant(next.paymentId(), next.userId(), next.credits(), next.previousPaymentId());
    }
}

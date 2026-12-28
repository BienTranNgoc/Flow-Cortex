package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.billing.api.StartedPlans.StartedPlan;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PlanCreditReconcileJobTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final StartedPlans plans = mock(StartedPlans.class);
    private final PlanCredits credits = mock(PlanCredits.class);
    private final PlanCreditReconcileJob job =
            new PlanCreditReconcileJob(plans, credits, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void eachMemberIsCaughtUpOnceAndOneFailureStopsNoOther() {
        UUID broken = UUID.randomUUID();
        UUID uncredited = UUID.randomUUID();
        UUID ended = UUID.randomUUID();
        UUID running = UUID.randomUUID();
        when(plans.uncredited(NOW, NOW.minus(PlanCreditReconcileJob.GRACE), PlanCreditReconcileJob.BATCH_SIZE))
                .thenReturn(List.of(period(broken), period(uncredited), period(uncredited)));
        List<UUID> page = List.of(uncredited, ended, running);
        when(credits.withPlanCredit(new UUID(0, 0), PlanCreditReconcileJob.BATCH_SIZE)).thenReturn(page);
        when(plans.withoutPlan(page, NOW)).thenReturn(Set.of(uncredited, ended));
        doThrow(new IllegalStateException("down")).when(credits).catchUp(broken, NOW);

        assertThatCode(job::run).doesNotThrowAnyException();

        verify(credits).catchUp(broken, NOW);
        verify(credits).catchUp(uncredited, NOW);
        verify(credits).catchUp(ended, NOW);
        verify(credits).withPlanCredit(new UUID(0, 0), PlanCreditReconcileJob.BATCH_SIZE);
        verifyNoMoreInteractions(credits);
    }

    @Test
    void aFullPageOfWalletsIsFollowedByTheNextOne() {
        List<UUID> full = IntStream.rangeClosed(1, PlanCreditReconcileJob.BATCH_SIZE)
                .mapToObj(i -> new UUID(0, i)).toList();
        when(credits.withPlanCredit(new UUID(0, 0), PlanCreditReconcileJob.BATCH_SIZE)).thenReturn(full);
        when(plans.withoutPlan(any(), any())).thenReturn(Collections.emptySet());

        job.run();

        verify(credits).withPlanCredit(full.getLast(), PlanCreditReconcileJob.BATCH_SIZE);
    }

    @Test
    void itRunsEveryMinute() {
        assertThat(job.interval()).hasMinutes(1);
    }

    private static StartedPlan period(UUID member) {
        return new StartedPlan(UUID.randomUUID(), member, 140_000, null, false);
    }
}

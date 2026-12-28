package com.flowcortex.credit.application;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.billing.api.StartedPlans.StartedPlan;
import com.flowcortex.jobs.api.ClusterJob;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Brings the plan credit of members up to date, each member in a transaction of its own: those with a started
 * period not granted yet, and those holding plan credit without a plan. The grace leaves a period that has just
 * started to its event; a period bought ahead has none. The read has no age limit: a period stays in it until
 * credited, and one that keeps failing is logged on every pass.
 * shortcut: more than BATCH_SIZE periods that always fail would hold back newer ones; page past them if so.
 */
@Component
public class PlanCreditReconcileJob implements ClusterJob {

    static final Duration GRACE = Duration.ofMinutes(2);
    static final int BATCH_SIZE = 200;

    private static final Logger LOG = LoggerFactory.getLogger(PlanCreditReconcileJob.class);

    private final StartedPlans plans;
    private final PlanCredits credits;
    private final Clock clock;

    PlanCreditReconcileJob(StartedPlans plans, PlanCredits credits, Clock clock) {
        this.plans = plans;
        this.credits = credits;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "credit.plan-credit-reconcile";
    }

    @Override
    public Duration interval() {
        return Duration.ofMinutes(1);
    }

    @Override
    public void run() {
        Instant now = clock.instant();
        Set<UUID> visited = new HashSet<>();
        for (StartedPlan plan : plans.uncredited(now, now.minus(GRACE), BATCH_SIZE)) {
            if (visited.add(plan.userId())) {
                catchUp(plan.userId(), now);
            }
        }
        UUID after = new UUID(0, 0);
        List<UUID> page;
        do {
            page = credits.withPlanCredit(after, BATCH_SIZE);
            for (UUID member : plans.withoutPlan(page, now)) {
                if (visited.add(member)) {
                    catchUp(member, now);
                }
            }
            after = page.isEmpty() ? after : page.getLast();
        } while (page.size() == BATCH_SIZE);
    }

    private void catchUp(UUID member, Instant now) {
        try {
            for (StartedPlan plan : credits.catchUp(member, now)) {
                // Only a grant an event should have made is worth a warning.
                if (!plan.boughtAhead()) {
                    LOG.warn("Credits: outcome=plan_reconciled payment={} userId={}", plan.paymentId(), member);
                }
            }
        } catch (RuntimeException e) {
            LOG.error("Credits: outcome=plan_reconcile_failed userId={}", member, e);
        }
    }
}

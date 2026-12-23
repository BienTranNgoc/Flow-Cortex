package com.flowcortex.credit.application;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.billing.api.StartedPlans.StartedPlan;
import com.flowcortex.jobs.api.ClusterJob;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Grants the credits of started plans whose event did not, each in a transaction of its own. The grace leaves a
 * period that has just started to its event. The read has no age limit: a period stays in it until credited, and
 * one that keeps failing is logged on every pass.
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
        return Duration.ofMinutes(5);
    }

    @Override
    public void run() {
        for (StartedPlan plan : plans.uncredited(clock.instant().minus(GRACE), BATCH_SIZE)) {
            try {
                credits.grant(plan.paymentId(), plan.userId(), plan.credits(), plan.previousPaymentId());
                LOG.warn("Credits: outcome=plan_reconciled payment={} userId={}", plan.paymentId(), plan.userId());
            } catch (RuntimeException e) {
                LOG.error("Credits: outcome=plan_reconcile_failed payment={} userId={}", plan.paymentId(),
                        plan.userId(), e);
            }
        }
    }
}

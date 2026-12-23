package com.flowcortex.credit.application;

import com.flowcortex.billing.api.PaidTopup;
import com.flowcortex.billing.api.PaidTopups;
import com.flowcortex.jobs.api.ClusterJob;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Completes paid top-ups whose credit effect is missing, each in a transaction of its own. The grace leaves a
 * payment that has just moved to its event.
 */
@Component
public class PaidTopupReconcileJob implements ClusterJob {

    static final Duration GRACE = Duration.ofMinutes(2);
    static final int BATCH_SIZE = 200;

    private static final Logger LOG = LoggerFactory.getLogger(PaidTopupReconcileJob.class);

    private final PaidTopups topups;
    private final CreditPurchases purchases;
    private final Clock clock;

    PaidTopupReconcileJob(PaidTopups topups, CreditPurchases purchases, Clock clock) {
        this.topups = topups;
        this.purchases = purchases;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "credit.paid-topup-reconcile";
    }

    @Override
    public Duration interval() {
        return Duration.ofMinutes(5);
    }

    @Override
    public void run() {
        for (PaidTopup topup : topups.unfulfilled(clock.instant().minus(GRACE), BATCH_SIZE)) {
            try {
                purchases.settle(topup.transactionId());
                LOG.warn("Credits: outcome=purchase_reconciled payment={} userId={} status={}",
                        topup.transactionId(), topup.userId(), topup.status());
            } catch (RuntimeException e) {
                LOG.error("Credits: outcome=purchase_reconcile_failed payment={} userId={}", topup.transactionId(),
                        topup.userId(), e);
            }
        }
    }
}

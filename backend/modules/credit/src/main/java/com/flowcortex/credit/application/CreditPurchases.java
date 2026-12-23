package com.flowcortex.credit.application;

import com.flowcortex.billing.api.PaidTopup;
import com.flowcortex.billing.api.PaidTopups;
import com.flowcortex.credit.infrastructure.CreditPurchaseRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Brings the wallet in line with a paid top-up. It acts on the payment as it stands now, not on what an event
 * said, so repeated, late and out-of-order events end in the same place: bought credit added once, and taken back
 * once when the payment is reversed. Runs whatever the credits switch says, because the member has paid.
 */
@Service
public class CreditPurchases {

    private static final Logger LOG = LoggerFactory.getLogger(CreditPurchases.class);
    private static final String PARTIALLY_REFUNDED = "partially_refunded";

    private final PaidTopups topups;
    private final CreditPurchaseRepository purchases;
    private final Clock clock;

    CreditPurchases(PaidTopups topups, CreditPurchaseRepository purchases, Clock clock) {
        this.topups = topups;
        this.purchases = purchases;
        this.clock = clock;
    }

    /** Whether the payment is a paid top-up; its credit is settled when it is. */
    @Transactional
    public boolean settle(UUID paymentId) {
        PaidTopup topup = topups.find(paymentId).orElse(null);
        if (topup == null) {
            return false;
        }
        Instant now = clock.instant();
        if (purchases.credit(paymentId, topup.userId(), topup.credits(), now)) {
            LOG.info("Credits: outcome=purchase userId={} payment={} amount={}", topup.userId(), paymentId,
                    topup.credits());
        }
        if (topup.reversed()) {
            purchases.reverse(paymentId, topup.userId(), topup.credits(), now).ifPresent(shortfall -> {
                if (shortfall > 0) {
                    LOG.warn("Credits: outcome=reversal_short userId={} payment={} amount={} shortfall={}",
                            topup.userId(), paymentId, topup.credits(), shortfall);
                } else {
                    LOG.info("Credits: outcome=reversal userId={} payment={} amount={}", topup.userId(), paymentId,
                            topup.credits());
                }
            });
        } else if (PARTIALLY_REFUNDED.equals(topup.status())) {
            LOG.error("Credits: outcome=partial_refund_needs_person userId={} payment={}; no credit was taken back",
                    topup.userId(), paymentId);
        }
        topups.markFulfilled(paymentId, topup.status());
        return true;
    }
}

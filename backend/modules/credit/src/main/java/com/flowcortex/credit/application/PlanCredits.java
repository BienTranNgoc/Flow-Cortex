package com.flowcortex.credit.application;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.credit.infrastructure.PlanCreditRepository;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Grant;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Wallet;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The plan part of a wallet. Credits of a started plan are added whatever the credits switch says, once per
 * payment.
 */
@Service
public class PlanCredits {

    private static final Logger LOG = LoggerFactory.getLogger(PlanCredits.class);

    private final PlanCreditRepository plans;
    private final StartedPlans periods;
    private final Clock clock;

    PlanCredits(PlanCreditRepository plans, StartedPlans periods, Clock clock) {
        this.plans = plans;
        this.periods = periods;
        this.clock = clock;
    }

    /**
     * Adds the plan's credits. Unspent plan credit carries over from the period this one ended early, at most
     * {@code credits}; the rest of the plan part is removed.
     *
     * @param previousPaymentId the payment of the period ended early, or null when none was running
     * @throws IllegalStateException while the previous payment's credits are not granted yet, so that the event
     *         is delivered again after them
     */
    @Transactional
    public void grant(UUID paymentId, UUID userId, long credits, UUID previousPaymentId) {
        Wallet wallet = plans.lockWallet(userId);
        if (plans.findGrant(userId, paymentId).isPresent()) {
            periods.markCredited(paymentId, clock.instant());
            LOG.info("Credits: outcome=plan_duplicate userId={} paymentId={}", userId, paymentId);
            return;
        }
        if (previousPaymentId != null && plans.findGrant(userId, previousPaymentId).isEmpty()) {
            throw new IllegalStateException("The credits of plan payment " + previousPaymentId
                    + " are not granted yet; payment " + paymentId + " waits for them");
        }
        long carried = previousPaymentId == null ? 0 : Math.min(wallet.planBalance(), credits);
        long expired = wallet.planBalance() - carried;
        Instant now = clock.instant();
        plans.grant(paymentId, userId, credits, carried, expired, now);
        periods.markCredited(paymentId, now);
        LOG.info("Credits: outcome=plan userId={} paymentId={} amount={} carried={} expired={}", userId, paymentId,
                credits, carried, expired);
    }

    /** Both parts of the wallet, read together. */
    @Transactional(readOnly = true)
    public Wallet wallet(UUID userId) {
        return plans.wallet(userId);
    }

    /** What the payment granted this member; empty when it granted them nothing. */
    @Transactional(readOnly = true)
    public Optional<Grant> grantOf(UUID userId, UUID paymentId) {
        return plans.findGrant(userId, paymentId);
    }
}

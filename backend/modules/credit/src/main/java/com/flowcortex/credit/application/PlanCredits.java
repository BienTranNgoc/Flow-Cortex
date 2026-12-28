package com.flowcortex.credit.application;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.billing.api.StartedPlans.StartedPlan;
import com.flowcortex.credit.infrastructure.PlanCreditRepository;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Expiry;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Grant;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Wallet;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The plan part of a wallet. Credits of a started plan are added whatever the credits switch says, once per
 * payment, and what is left of them is removed when the member has no plan any more.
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
     * Brings the member's plan part up to date: grants every started period not granted yet, oldest first, then
     * removes the whole part when no plan is left. Repeating it changes nothing.
     *
     * @param startedBy a time the caller knows has passed, as another instance's clock may be ahead
     * @return the periods granted
     */
    @Transactional
    public List<StartedPlan> catchUp(UUID userId, Instant startedBy) {
        plans.lockWallet(userId);
        // Read after the lock, so a plan paid meanwhile is seen.
        Instant now = clock.instant();
        Instant seen = startedBy.isAfter(now) ? startedBy : now;
        List<StartedPlan> pending = new ArrayList<>(periods.uncreditedOf(userId, seen));
        List<StartedPlan> granted = List.copyOf(pending);
        while (!pending.isEmpty()) {
            // A time skip can move an upgrade's start before the start of the period it ended.
            StartedPlan next = pending.stream()
                    .filter(plan -> pending.stream()
                            .noneMatch(other -> other.paymentId().equals(plan.previousPaymentId())))
                    .findFirst().orElse(pending.getFirst());
            grant(next.paymentId(), userId, next.credits(), next.previousPaymentId());
            pending.remove(next);
        }
        removeLeftOfEndedPlan(userId, seen);
        return granted;
    }

    /**
     * Adds the plan's credits. Unspent plan credit carries over from the period this one ended early, at most
     * {@code credits}; the rest of the plan part is removed.
     *
     * @param previousPaymentId the payment of the period ended early, or null when none was running
     * @throws IllegalStateException while the previous payment's credits are not granted yet, so that the caller
     *         tries again after them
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

    /** What was removed at the end of the member's newest ended period; empty while nothing was. */
    @Transactional(readOnly = true)
    public Optional<Expiry> lastExpiry(UUID userId) {
        return periods.newestEndedPeriod(userId, clock.instant())
                .flatMap(periodId -> plans.expiryOf(userId, periodId));
    }

    /** The wallets holding plan credit, after {@code after} in the order of member ids. */
    @Transactional(readOnly = true)
    public List<UUID> withPlanCredit(UUID after, int limit) {
        return plans.withPlanCredit(after, limit);
    }

    /** The caller holds the wallet. */
    private void removeLeftOfEndedPlan(UUID userId, Instant now) {
        long left = plans.wallet(userId).planBalance();
        if (left == 0 || periods.withoutPlan(List.of(userId), now).isEmpty()) {
            return;
        }
        periods.newestEndedPeriod(userId, now).ifPresent(periodId -> {
            plans.expire(userId, periodId, left, clock.instant());
            LOG.info("Credits: outcome=plan_expired userId={} periodId={} amount={}", userId, periodId, left);
        });
    }
}

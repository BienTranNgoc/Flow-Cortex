package com.flowcortex.billing.plan;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.billing.api.PlanStartedEvent;
import com.flowcortex.billing.ledger.PaymentReviewRepository;
import com.flowcortex.billing.plan.PlanPeriodRepository.Period;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Decides what a paid plan order does, inside the transaction that marks it paid: a failure here rolls the
 * settlement back, and the notice is applied again later.
 */
@Component
class PlanSettlement {

    private static final Logger LOG = LoggerFactory.getLogger(PlanSettlement.class);

    private final PlanPeriodRepository periods;
    private final PaymentReviewRepository reviews;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    PlanSettlement(PlanPeriodRepository periods, PaymentReviewRepository reviews, ApplicationEventPublisher events,
            Clock clock) {
        this.periods = periods;
        this.reviews = reviews;
        this.events = events;
        this.clock = clock;
    }

    @EventListener
    void on(PaymentStatusChangedEvent event) {
        if (!"plan_purchase".equals(event.kind()) || !"succeeded".equals(event.toStatus()) || event.credits() == null
                || !periods.isSimulatedOrder(event.transactionId())) {
            return;
        }
        periods.lockMember(event.userId());
        if (periods.startedBy(event.transactionId())) {
            return;
        }
        // Read after the lock, so a period another payment just started lies in the past.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String tier = event.itemRef().substring(0, event.itemRef().indexOf(':'));
        List<Period> unended = periods.unended(event.userId(), now);
        if (unended.size() > 1) {
            reviews.holdPlanPayment(event.transactionId(), event.amountVnd(), event.evidenceRef(), now);
            return;
        }
        Period running = unended.isEmpty() ? null : unended.getFirst();
        boolean upgrade = running != null && event.itemRef().endsWith(":monthly")
                && periods.position(tier) > running.position();
        if (running != null && !upgrade) {
            // Its credits belong to its start, so nothing is announced.
            periods.insert(event.userId(), tier, event.transactionId(), null, running.endsAt(),
                    PlanMonth.after(running.endsAt()), now);
            LOG.info("Plan: outcome=scheduled userId={} paymentId={} tier={} startsAt={}", event.userId(),
                    event.transactionId(), tier, running.endsAt());
            return;
        }
        if (upgrade) {
            periods.endEarly(running.id(), now);
        }
        Instant endsAt = PlanMonth.after(now);
        UUID previous = upgrade ? running.paymentId() : null;
        periods.insert(event.userId(), tier, event.transactionId(), previous, now, endsAt, now);
        events.publishEvent(new PlanStartedEvent(event.transactionId(), event.userId(), tier, event.credits(), now,
                endsAt, previous));
        LOG.info("Plan: outcome=started userId={} paymentId={} tier={} endsAt={}", event.userId(),
                event.transactionId(), tier, endsAt);
    }
}

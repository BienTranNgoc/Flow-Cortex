package com.flowcortex.billing.api;

import java.time.Instant;
import java.util.UUID;

/**
 * A paid plan period started. Published in the transaction that starts it, so a listener in another module
 * receives it after commit, at least once, and in no order.
 *
 * @param paymentId the payment that bought the period
 * @param credits the credits of the plan's month, fixed when the order was opened
 * @param previousPaymentId the payment of the period this one ended early, or null when none was running
 */
public record PlanStartedEvent(
        UUID paymentId,
        UUID userId,
        String tierId,
        long credits,
        Instant startedAt,
        Instant endsAt,
        UUID previousPaymentId) {
}

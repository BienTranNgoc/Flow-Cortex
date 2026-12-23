package com.flowcortex.billing.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The started plan periods whoever keeps the credit reads after a {@link PlanStartedEvent} and marks. */
public interface StartedPlans {

    /**
     * @param credits the credits of the plan's month, fixed when the order was opened
     * @param previousPaymentId the payment of the period this one ended early, or null when none was running
     */
    record StartedPlan(UUID paymentId, UUID userId, long credits, UUID previousPaymentId) {
    }

    /**
     * Periods that started at or before {@code startedBefore} and are not marked credited, however old, oldest
     * first, so a member's earlier period comes before the one that waits for it.
     */
    List<StartedPlan> uncredited(Instant startedBefore, int limit);

    /** Records that the period of the payment has its credits; joins the caller's transaction. */
    void markCredited(UUID paymentId, Instant now);
}

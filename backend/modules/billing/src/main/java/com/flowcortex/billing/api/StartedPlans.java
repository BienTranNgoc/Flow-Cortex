package com.flowcortex.billing.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** The plan periods whoever keeps the credit reads to add the credits of a started one and remove them at its end. */
public interface StartedPlans {

    /**
     * @param credits the credits of the plan's month, fixed when the order was opened
     * @param previousPaymentId the payment of the period this one ended early, or null when none was running
     * @param boughtAhead the period was paid before it started, so no event announced its start
     */
    record StartedPlan(UUID paymentId, UUID userId, long credits, UUID previousPaymentId, boolean boughtAhead) {
    }

    /**
     * Started periods of any member that are not marked credited, however old, oldest first: those bought ahead
     * that started at or before {@code now}, the others that started at or before {@code announcedBefore}.
     */
    List<StartedPlan> uncredited(Instant now, Instant announcedBefore, int limit);

    /** The member's periods started at or before {@code now} and not marked credited, oldest first. */
    List<StartedPlan> uncreditedOf(UUID userId, Instant now);

    /** Records that the period of the payment has its credits; joins the caller's transaction. */
    void markCredited(UUID paymentId, Instant now);

    /**
     * Those of the members with no period that is running or still to come. A start a little ahead of
     * {@code now} counts, as another instance's clock may be ahead.
     */
    Set<UUID> withoutPlan(Collection<UUID> userIds, Instant now);

    /** The member's newest period that ran to its end, not one an upgrade ended early. */
    Optional<UUID> newestEndedPeriod(UUID userId, Instant now);
}

package com.flowcortex.billing.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The paid top-ups whoever keeps the credit reads after a {@link PaymentStatusChangedEvent}, and settles. */
public interface PaidTopups {

    /**
     * The top-up as it stands now; empty for a payment that is not a top-up or was never paid, and for a held
     * order, whose money came after it closed or after its own refund and waits for a person instead.
     */
    Optional<PaidTopup> find(UUID transactionId);

    /**
     * Top-ups whose status last changed at or before {@code changedBefore} and is not the one marked fulfilled,
     * oldest change first.
     */
    List<PaidTopup> unfulfilled(Instant changedBefore, int limit);

    /** Records that the credit effect of {@code status} is done; joins the caller's transaction. */
    void markFulfilled(UUID transactionId, String status);
}

package com.flowcortex.credit.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Snapshot of a pre-authorized credit hold and its settlement state.
 * {@code scopeId} and {@code settledAmount} are nullable (unscoped or not yet settled).
 */
public record CreditReservation(
        UUID id,
        UUID userId,
        String sourceKind,
        UUID sourceId,
        UUID scopeId,
        long reservedAmount,
        Long settledAmount,
        ReservationStatus status,
        Instant createdAt,
        Instant updatedAt) {
}

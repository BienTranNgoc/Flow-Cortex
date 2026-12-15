package com.flowcortex.credit.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Atomic credit pre-authorization (reserve / settle / release) and spend aggregation port.
 * <p>
 * When {@code flowcortex.credits.enabled} is {@code false}, {@link #reserve}, {@link #settle}, and
 * {@link #release} bypass wallet checks and DB writes and return a zero-cost {@link ReservationStatus#RELEASED}
 * reservation.
 */
public interface CreditReservations {

    /**
     * Atomically deducts {@code maxCredits} from the user's wallet and records an active reservation.
     *
     * @param scopeId optional secondary scope (for example a teammate bot id)
     * @throws IllegalArgumentException if {@code userId}, {@code sourceKind}, or {@code sourceId} is null/blank,
     *         or {@code maxCredits <= 0}
     * @throws InsufficientCreditsException if the wallet does not hold at least {@code maxCredits}
     */
    CreditReservation reserve(UUID userId, String sourceKind, UUID sourceId, UUID scopeId, long maxCredits);

    /**
     * Finalizes a reservation at {@code actualCredits}, refunding {@code reservedAmount - actualCredits}
     * to the wallet and writing one ledger debit row when {@code actualCredits > 0}. Idempotent if the
     * reservation is already settled or released.
     *
     * @throws IllegalArgumentException if {@code reservationId} is null, {@code actualCredits < 0},
     *         {@code actualCredits > reservedAmount}, or the reservation does not exist (when credits are enabled)
     */
    CreditReservation settle(UUID reservationId, long actualCredits);

    /**
     * Cancels an active reservation and refunds its full {@code reservedAmount} to the wallet without
     * writing a ledger row. Idempotent if already settled or released.
     *
     * @throws IllegalArgumentException if {@code reservationId} is null or unknown (when credits are enabled)
     */
    CreditReservation release(UUID reservationId);

    /**
     * Returns total credits spent since {@code since} (inclusive) for {@code sourceKind}: settled debit
     * ledger rows plus currently active ({@code reserved}) reservations. {@code userId} and {@code scopeId}
     * are optional filters; omitting either aggregates across all users or scopes.
     *
     * @throws IllegalArgumentException if {@code sourceKind} is null/blank or {@code since} is null
     */
    long spentSince(UUID userId, String sourceKind, UUID scopeId, Instant since);
}

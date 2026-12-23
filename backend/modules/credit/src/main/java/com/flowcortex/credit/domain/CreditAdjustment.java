package com.flowcortex.credit.domain;

import java.time.Instant;
import java.util.UUID;

/** Credit an admin added ({@code amount > 0}) or removed; {@code id} is also the id of its ledger entry. */
public record CreditAdjustment(UUID id, UUID userId, UUID actorId, long amount, String reason, UUID idempotencyKey,
        Instant createdAt) {

    /** Whether {@code other} asks for the same movement, so a repeated key may answer with this one. */
    public boolean sameRequest(CreditAdjustment other) {
        return userId.equals(other.userId) && amount == other.amount && reason.equals(other.reason);
    }
}

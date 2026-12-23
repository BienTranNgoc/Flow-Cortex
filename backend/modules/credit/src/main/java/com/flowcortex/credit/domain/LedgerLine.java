package com.flowcortex.credit.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One ledger entry as it is listed. {@code amount} is signed: what the entry did to the balance. {@code runId}
 * is null when no workflow run caused it; {@code reason} and {@code actorId} are set for an adjustment only and
 * are for staff.
 */
public record LedgerLine(UUID id, LedgerEntryType type, long amount, UUID runId, Instant createdAt, String reason,
        UUID actorId) {
}

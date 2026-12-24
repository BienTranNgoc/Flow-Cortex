package com.flowcortex.billing.api;

import java.time.Instant;
import java.util.UUID;

/**
 * The dates of a member's plan periods were moved earlier. Published in the transaction that moves them, so a
 * listener in another module receives it after commit, at least once.
 *
 * @param skippedAt the time the periods were moved against
 */
public record PlanTimeSkippedEvent(UUID userId, Instant skippedAt) {
}

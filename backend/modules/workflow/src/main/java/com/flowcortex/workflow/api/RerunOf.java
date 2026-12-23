package com.flowcortex.workflow.api;

import java.time.Instant;
import java.util.UUID;

/**
 * The run a new run does over again.
 *
 * @param runId the owner's earlier run
 * @param repeatConfirmedAt when the member agreed to send again what that run may have sent; {@code null} when nobody
 *     agreed, and then nothing it sent is sent again
 */
public record RerunOf(UUID runId, Instant repeatConfirmedAt) {
}

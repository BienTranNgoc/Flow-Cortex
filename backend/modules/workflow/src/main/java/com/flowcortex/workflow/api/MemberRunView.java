package com.flowcortex.workflow.api;

import java.time.Instant;
import java.util.UUID;

/** A run as its owner's run history lists it; {@code input} is the run's display input. */
public record MemberRunView(
        UUID id, UUID workflowId, String workflowName, String input, String status, Instant startedAt,
        Instant finishedAt) {
}

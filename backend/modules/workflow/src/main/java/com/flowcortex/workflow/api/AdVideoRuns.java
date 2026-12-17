package com.flowcortex.workflow.api;

import java.util.List;
import java.util.UUID;

/** Starts the seeded Ad Video workflow for a member from a confirmed draft. */
public interface AdVideoRuns {

    /**
     * Starts a Ad Video run. When {@code requestKey} is not {@code null} the start is idempotent per owner:
     * a key already used by {@code ownerId} returns that run unchanged and creates nothing, including when two
     * starts with the same key race.
     * @throws jakarta.validation.ConstraintViolationException if the draft or the upload selection is invalid
     *         (exactly one image, no duplicates); nothing is created
     * @throws org.springframework.web.server.ResponseStatusException 503 while Ad Video, workflows or the
     *         media engine is switched off
     */
    RunView start(UUID ownerId, AdVideoDraft draft, List<UUID> uploadIds, boolean acknowledgeCost,
            String requestKey);
}

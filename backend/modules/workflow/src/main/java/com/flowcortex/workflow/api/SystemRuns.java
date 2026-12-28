package com.flowcortex.workflow.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Prices, starts and reads the runs a server module makes of the film system workflow. The caller owns the rules of
 * what may be asked: a request is trusted, and only its sources are checked against the owner.
 */
public interface SystemRuns {

    /**
     * The credits of each step a start of {@code request} would run. Stores and charges nothing and reads no source.
     * @throws org.springframework.web.server.ResponseStatusException 503 while workflows or the media engine is
     *         switched off
     */
    WorkflowEstimateView quote(UUID ownerId, SystemRunRequest request);

    /**
     * Starts the run at the total agreed to. A {@code requestKey} already used by {@code ownerId} returns that run
     * and creates, copies and charges nothing, including when two starts race. A retry of an item is a new key.
     * @throws com.flowcortex.shared.web.ConflictException {@code SYSTEM_RUN_PRICE_CHANGED} when the current total
     *         differs from {@code agreedCredits} or a step has no price
     * @throws com.flowcortex.shared.web.NotFoundException when a source output is not a file of the owner's
     * @throws com.flowcortex.credit.api.InsufficientCreditsException when the balance is below the total
     */
    RunView start(UUID ownerId, SystemRunRequest request, long agreedCredits, String requestKey);

    /** The run that an earlier {@link #start} of {@code ownerId} under {@code requestKey} created. */
    Optional<UUID> started(UUID ownerId, String requestKey);

    /**
     * The clip region block for the request at hand, to ask at a press before anything is marked. Does nothing
     * without a request or while the clip provider is not restricted. Takes no daily place.
     * @throws ClipRegionBlockedException from a blocked region
     */
    void requireClipRegion();

    /** The state of each of the owner's system runs among {@code runIds}; other ids are left out. */
    List<SystemRunState> states(UUID ownerId, Collection<UUID> runIds);

    /**
     * Gives back what a completed system run of the owner's charged, for a run whose result turned out unusable
     * through no fault of theirs. A second call, another owner's run or another workflow's run changes nothing.
     */
    void refund(UUID ownerId, UUID runId);

    /**
     * When a step under way of each of the owner's system runs among {@code runIds} was last heard from. A run whose
     * step nobody picked up yet, or with nothing under way, is left out.
     */
    Map<UUID, Instant> lastHeard(UUID ownerId, Collection<UUID> runIds);
}

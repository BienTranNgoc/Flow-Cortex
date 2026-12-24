package com.flowcortex.workflow.api;

import java.util.UUID;

/** Turns an approved scene plan into one priced run that makes one vertical video. */
public interface ComposedVideos {

    /**
     * Whether composed videos, workflows and the media engine are all switched on. While false, {@link #quote} and
     * {@link #start} answer 503.
     */
    boolean available();

    /**
     * The credits of each step a start of {@code plan} would run, in step order. Stores and charges nothing and does
     * not read the member's uploads.
     * @throws jakarta.validation.ConstraintViolationException if the plan is outside its limits
     * @throws org.springframework.web.server.ResponseStatusException 503 while composed videos, workflows or the
     *         media engine is switched off
     */
    WorkflowEstimateView quote(UUID ownerId, ComposedVideoPlan plan);

    /**
     * Starts the run of {@code plan} at the total the member agreed to. A {@code requestKey} already used by
     * {@code ownerId} returns that run and creates, copies and charges nothing, including when two starts race.
     * @throws jakarta.validation.ConstraintViolationException if the plan is outside its limits
     * @throws com.flowcortex.shared.web.ConflictException {@code COMPOSED_VIDEO_PRICE_CHANGED} when the current total
     *         differs from {@code agreedCredits} or a step has no price
     * @throws org.springframework.web.server.ResponseStatusException 503 while composed videos, workflows or the
     *         media engine is switched off
     */
    RunView start(UUID ownerId, ComposedVideoPlan plan, long agreedCredits, boolean acknowledgeCost,
            String requestKey);
}

package com.flowcortex.workflow.api;

import java.util.UUID;

/** The clip region and daily-limit verdict for the current request, read without taking a place. */
public interface ClipAvailabilityReader {

    /** @param ownerId the caller, or {@code null} for an anonymous one, who is judged by region alone */
    ClipAvailability forOwner(UUID ownerId);
}

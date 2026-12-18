package com.flowcortex.workflow.api;

/** The request comes from a region where clip steps may not run; answers 403 {@link #CODE}. */
public class ClipRegionBlockedException extends RuntimeException {

    public static final String CODE = "CLIP_REGION_BLOCKED";
    public static final String MESSAGE_KEY = "workflow.clipGuard.regionBlocked";

    public ClipRegionBlockedException() {
        super(MESSAGE_KEY);
    }
}

package com.flowcortex.workflow.api;

import java.time.Instant;

/** The member used all of the day's clip runs; answers 429 {@link #CODE} with the limit and when it reopens. */
public class ClipDailyLimitException extends RuntimeException {

    public static final String CODE = "CLIP_DAILY_LIMIT";
    public static final String MESSAGE_KEY = "workflow.clipGuard.dailyLimit";

    private final int limit;
    private final Instant reopensAt;

    public ClipDailyLimitException(int limit, Instant reopensAt) {
        super(MESSAGE_KEY);
        this.limit = limit;
        this.reopensAt = reopensAt;
    }

    public int limit() {
        return limit;
    }

    public Instant reopensAt() {
        return reopensAt;
    }
}

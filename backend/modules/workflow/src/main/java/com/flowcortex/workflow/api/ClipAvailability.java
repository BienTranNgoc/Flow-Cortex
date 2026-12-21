package com.flowcortex.workflow.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Whether the caller may start a clip run now. {@code reason} is set only when not available; {@code limit} and
 * {@code reopensAt} only for {@link Reason#DAILY_LIMIT}. {@code coldStartNotice} is true exactly when the clip provider
 * is the one whose first clip can wait minutes for a machine, whatever else the guard says.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ClipAvailability(boolean available, Reason reason, Integer limit, Instant reopensAt,
        boolean coldStartNotice) {

    public enum Reason {
        REGION,
        DAILY_LIMIT
    }

    public static ClipAvailability open() {
        return new ClipAvailability(true, null, null, null, false);
    }

    public static ClipAvailability regionBlocked() {
        return new ClipAvailability(false, Reason.REGION, null, null, false);
    }

    public static ClipAvailability dailyLimit(int limit, Instant reopensAt) {
        return new ClipAvailability(false, Reason.DAILY_LIMIT, limit, reopensAt, false);
    }

    public ClipAvailability withColdStartNotice(boolean coldStartNotice) {
        return new ClipAvailability(available, reason, limit, reopensAt, coldStartNotice);
    }
}

package com.flowcortex.workflow.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Whether the caller may start a clip run now. {@code reason} is set only when not available; {@code limit} and
 * {@code reopensAt} only for {@link Reason#DAILY_LIMIT}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ClipAvailability(boolean available, Reason reason, Integer limit, Instant reopensAt) {

    public enum Reason {
        REGION,
        DAILY_LIMIT
    }

    public static ClipAvailability open() {
        return new ClipAvailability(true, null, null, null);
    }

    public static ClipAvailability regionBlocked() {
        return new ClipAvailability(false, Reason.REGION, null, null);
    }

    public static ClipAvailability dailyLimit(int limit, Instant reopensAt) {
        return new ClipAvailability(false, Reason.DAILY_LIMIT, limit, reopensAt);
    }
}

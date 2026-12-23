package com.flowcortex.billing.plan;

import java.time.Instant;
import java.time.ZoneId;

/** The length of a plan period. */
final class PlanMonth {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private PlanMonth() {
    }

    /** The same day and time one calendar month later in Vietnam, clamped to a shorter month's last day. */
    static Instant after(Instant start) {
        return start.atZone(VIETNAM).plusMonths(1).toInstant();
    }
}

package com.flowcortex.billing.plan;

import java.time.Instant;
import java.time.ZoneId;

/** From when the period after a running one can be bought. */
public final class RenewalWindow {

    /** Days before the day a period ends, by the Vietnam calendar. */
    public static final int DAYS = 7;

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private RenewalWindow() {
    }

    /** The start of the Vietnam day that is {@link #DAYS} days before the Vietnam day of {@code endsAt}. */
    public static Instant opensAt(Instant endsAt) {
        return endsAt.atZone(VIETNAM).toLocalDate().minusDays(DAYS).atStartOfDay(VIETNAM).toInstant();
    }
}

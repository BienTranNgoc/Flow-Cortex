package com.flowcortex.workflow.application;

import java.time.Instant;
import java.util.UUID;

/**
 * The run request key of a scheduled fire. It is built from the claimed slot, not from the fire's random id, so
 * a second attempt at one slot presents the same key and the run start path returns the run the first one made.
 */
final class ScheduleRequestKeys {

    private ScheduleRequestKeys() {
    }

    /** {@code scheduled:<scheduleId>:<slot in epoch milliseconds>}. */
    static String scheduled(UUID scheduleId, Instant scheduledAt) {
        return "scheduled:" + scheduleId + ":" + scheduledAt.toEpochMilli();
    }
}

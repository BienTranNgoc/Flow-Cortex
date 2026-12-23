package com.flowcortex.workflow.api.schedule;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * A member's schedule. {@code status} is {@code active} or {@code paused}; {@code nextRunAt} and
 * {@code nextRunLocal} (the same instant in the schedule's zone) are {@code null} while paused, and
 * {@code pausedAt} is {@code null} while active. {@code pauseReason} is why the system paused the schedule, and
 * {@code null} while active and for a member's own pause. {@code values} holds the answers of the workflow's input
 * form, and is {@code null} for a schedule with a plain {@code input} or none.
 */
public record ScheduleView(
        UUID id, UUID workflowId, ScheduleFrequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth,
        LocalTime time, String timezone, String status, Instant pausedAt, String pauseReason, Instant nextRunAt,
        OffsetDateTime nextRunLocal, String input, boolean acknowledgeCost, Instant createdAt, Instant updatedAt,
        Map<String, Object> values) {

    public ScheduleView(UUID id, UUID workflowId, ScheduleFrequency frequency, DayOfWeek dayOfWeek,
            Integer dayOfMonth, LocalTime time, String timezone, String status, Instant pausedAt, String pauseReason,
            Instant nextRunAt, OffsetDateTime nextRunLocal, String input, boolean acknowledgeCost, Instant createdAt,
            Instant updatedAt) {
        this(id, workflowId, frequency, dayOfWeek, dayOfMonth, time, timezone, status, pausedAt, pauseReason,
                nextRunAt, nextRunLocal, input, acknowledgeCost, createdAt, updatedAt, null);
    }
}

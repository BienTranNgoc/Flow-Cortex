package com.flowcortex.workflow.api.schedule;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Map;

/**
 * What a member sets for a workflow. {@code dayOfWeek} is read only for a weekly schedule and
 * {@code dayOfMonth} (1 to 28) only for a monthly one; the other is stored empty. {@code timezone} is a
 * region id or {@code UTC}. {@code values} answers the workflow's input form by field key and is null for a workflow
 * without one, whose runs take {@code input}.
 */
public record SetSchedule(ScheduleFrequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth, LocalTime time,
        String timezone, boolean active, String input, boolean acknowledgeCost, Map<String, Object> values) {

    public SetSchedule(ScheduleFrequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth, LocalTime time,
            String timezone, boolean active, String input, boolean acknowledgeCost) {
        this(frequency, dayOfWeek, dayOfMonth, time, timezone, active, input, acknowledgeCost, null);
    }
}

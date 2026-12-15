package com.flowcortex.workflow.application;

import com.flowcortex.workflow.domain.WorkflowSchedule;
import java.lang.reflect.Constructor;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;
import org.springframework.test.util.ReflectionTestUtils;

/** Builds {@link WorkflowSchedule} rows for unit tests; the entity is read-only and has no public constructor. */
final class ScheduleRows {

    private ScheduleRows() {
    }

    static WorkflowSchedule daily(UUID ownerId, Instant cursor) {
        return row(UUID.randomUUID(), ownerId, "daily", null, null, LocalTime.of(8, 0), "UTC", cursor);
    }

    static WorkflowSchedule row(UUID id, UUID ownerId, String frequency, Short dayOfWeek, Short dayOfMonth,
            LocalTime time, String zone, Instant cursor) {
        try {
            Constructor<WorkflowSchedule> constructor = WorkflowSchedule.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            WorkflowSchedule row = constructor.newInstance();
            ReflectionTestUtils.setField(row, "id", id);
            ReflectionTestUtils.setField(row, "ownerId", ownerId);
            ReflectionTestUtils.setField(row, "workflowId", UUID.randomUUID());
            ReflectionTestUtils.setField(row, "frequency", frequency);
            ReflectionTestUtils.setField(row, "dayOfWeek", dayOfWeek);
            ReflectionTestUtils.setField(row, "dayOfMonth", dayOfMonth);
            ReflectionTestUtils.setField(row, "localTime", time);
            ReflectionTestUtils.setField(row, "timeZone", zone);
            ReflectionTestUtils.setField(row, "status", WorkflowSchedule.ACTIVE);
            ReflectionTestUtils.setField(row, "nextRunAt", cursor);
            ReflectionTestUtils.setField(row, "input", "hello");
            return row;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}

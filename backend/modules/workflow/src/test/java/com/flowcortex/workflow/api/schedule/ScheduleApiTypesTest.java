package com.flowcortex.workflow.api.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScheduleApiTypesTest {

    @Test
    void scheduleFrequencyRoundTripsWireAndRejectsUnknown() {
        assertThat(ScheduleFrequency.fromWire("daily")).isEqualTo(ScheduleFrequency.DAILY);
        assertThat(ScheduleFrequency.fromWire("weekly")).isEqualTo(ScheduleFrequency.WEEKLY);
        assertThat(ScheduleFrequency.fromWire("monthly")).isEqualTo(ScheduleFrequency.MONTHLY);
        assertThat(ScheduleFrequency.DAILY.wire()).isEqualTo("daily");
        assertThat(ScheduleFrequency.WEEKLY.wire()).isEqualTo("weekly");
        assertThat(ScheduleFrequency.MONTHLY.wire()).isEqualTo("monthly");
        assertThatThrownBy(() -> ScheduleFrequency.fromWire("hourly"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("hourly");
    }

    @Test
    void scheduleRequestExceptionCarriesFieldAndDetail() {
        LocalizedMessage detail = new LocalizedMessage("schedule.invalid");
        ScheduleRequestException ex = new ScheduleRequestException("timezone", detail);
        assertThat(ex.field()).isEqualTo("timezone");
        assertThat(ex.detail()).isEqualTo(detail);
        assertThat(ex.getMessage()).contains("timezone");
    }

    @Test
    void scheduleRecordsRetainAllComponents() {
        UUID id = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        OffsetDateTime nextLocal = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);

        SetSchedule set = new SetSchedule(ScheduleFrequency.WEEKLY, DayOfWeek.MONDAY, null, LocalTime.of(9, 30),
                "UTC", true, "hello", true);
        assertThat(set.frequency()).isEqualTo(ScheduleFrequency.WEEKLY);
        assertThat(set.dayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(set.active()).isTrue();

        ScheduleView view = new ScheduleView(id, wfId, ScheduleFrequency.DAILY, null, null, LocalTime.NOON,
                "UTC", "active", null, null, now, nextLocal, "in", false, now, now);
        assertThat(view.id()).isEqualTo(id);
        assertThat(view.nextRunLocal()).isEqualTo(nextLocal);

        ScheduleListItemView listItem = new ScheduleListItemView(view, "Daily Report");
        assertThat(listItem.workflowName()).isEqualTo("Daily Report");
        assertThat(listItem.schedule()).isEqualTo(view);

        ScheduleFireView fire = new ScheduleFireView(id, "manual", now, "started", runId, "running", null, null, now);
        assertThat(fire.trigger()).isEqualTo("manual");
        assertThat(fire.runId()).isEqualTo(runId);
    }
}

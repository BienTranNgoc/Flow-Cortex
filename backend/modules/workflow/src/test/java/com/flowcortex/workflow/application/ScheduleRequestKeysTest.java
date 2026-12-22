package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScheduleRequestKeysTest {

    private final UUID schedule = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final Instant slot = Instant.parse("2026-12-06T01:00:00Z");

    @Test
    void scheduledKeyIsScheduleIdAndEpochMillis() {
        assertThat(ScheduleRequestKeys.scheduled(schedule, slot))
                .isEqualTo("scheduled:11111111-1111-1111-1111-111111111111:" + slot.toEpochMilli());
    }

    @Test
    void twoSlotsOfOneScheduleDiffer() {
        assertThat(ScheduleRequestKeys.scheduled(schedule, slot))
                .isNotEqualTo(ScheduleRequestKeys.scheduled(schedule, slot.plusSeconds(86_400)));
    }

    @Test
    void sameSlotSameKey() {
        assertThat(ScheduleRequestKeys.scheduled(schedule, slot))
                .isEqualTo(ScheduleRequestKeys.scheduled(schedule, Instant.ofEpochMilli(slot.toEpochMilli())));
    }

    @Test
    void aScheduledKeyNeverCollidesWithAManualOne() {
        assertThat(ScheduleRequestKeys.scheduled(schedule, slot)).doesNotStartWith("schedule:");
    }
}

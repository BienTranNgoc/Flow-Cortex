package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.application.ScheduleTick.Kind;
import com.flowcortex.workflow.application.ScheduleTick.Planned;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The pure part of a pass: which due rows may be claimed and the slot each moves to. */
class ScheduleTickPlanTest {

    private final UUID owner = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-06T10:00:00Z");

    @Test
    void overdueByThreeDaysGetsTheFirstSlotAfterNow() {
        WorkflowSchedule row = ScheduleRows.daily(owner, Instant.parse("2026-12-03T08:00:00Z"));

        Planned planned = ScheduleTick.Plan.of(List.of(row), Set.of(owner), now).getFirst();

        assertThat(planned.kind()).isEqualTo(Kind.CLAIMABLE);
        assertThat(planned.next()).isEqualTo(Instant.parse("2026-12-07T08:00:00Z"));
    }

    @Test
    void dueExactlyNowGetsTomorrow() {
        WorkflowSchedule row = ScheduleRows.row(UUID.randomUUID(), owner, "daily", null, null, LocalTime.of(10, 0),
                "UTC", now);

        assertThat(ScheduleTick.Plan.of(List.of(row), Set.of(owner), now).getFirst().next())
                .isEqualTo(Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    void skippedBerlinTimeShiftsForward() {
        // 2027-03-28 02:30 does not exist in Berlin; the first slot after the cursor shifts to 03:30 local (01:30Z).
        Instant at = Instant.parse("2027-03-27T12:00:00Z");
        WorkflowSchedule row = ScheduleRows.row(UUID.randomUUID(), owner, "daily", null, null, LocalTime.of(2, 30),
                "Europe/Berlin", Instant.parse("2027-03-27T01:30:00Z"));

        assertThat(ScheduleTick.Plan.of(List.of(row), Set.of(owner), at).getFirst().next())
                .isEqualTo(Instant.parse("2027-03-28T01:30:00Z"));
    }

    @Test
    void unknownZoneIsRuleInvalid() {
        WorkflowSchedule row = ScheduleRows.row(UUID.randomUUID(), owner, "daily", null, null, LocalTime.of(8, 0),
                "Mars/Olympus", now.minusSeconds(60));

        Planned planned = ScheduleTick.Plan.of(List.of(row), Set.of(owner), now).getFirst();

        assertThat(planned.kind()).isEqualTo(Kind.RULE_INVALID);
        assertThat(planned.next()).isNull();
    }

    @Test
    void unknownFrequencyIsRuleInvalid() {
        WorkflowSchedule row = ScheduleRows.row(UUID.randomUUID(), owner, "yearly", null, null, LocalTime.of(8, 0),
                "UTC", now.minusSeconds(60));

        assertThat(ScheduleTick.Plan.of(List.of(row), Set.of(owner), now).getFirst().kind())
                .isEqualTo(Kind.RULE_INVALID);
    }

    @Test
    void inactiveOwnerKeepsItsRowOutOfClaimable() {
        UUID other = UUID.randomUUID();
        WorkflowSchedule active = ScheduleRows.daily(owner, now.minusSeconds(60));
        WorkflowSchedule inactive = ScheduleRows.daily(other, now.minusSeconds(60));

        List<Planned> planned = ScheduleTick.Plan.of(List.of(inactive, active), Set.of(owner), now);

        assertThat(planned).extracting(Planned::kind).containsExactly(Kind.INACTIVE, Kind.CLAIMABLE);
        assertThat(planned.getFirst().next()).isNotNull();
    }
}

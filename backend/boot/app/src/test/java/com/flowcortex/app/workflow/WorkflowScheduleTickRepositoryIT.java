package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository.StaleFire;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The SQL of the tick's repositories. Each test uses cursors in its own year, far before any other test's rows, so
 * {@code findDue}'s oldest-first order is not shared with them.
 */
@SpringBootTest
class WorkflowScheduleTickRepositoryIT extends AbstractWorkflowModuleIT {

    @Autowired
    private WorkflowScheduleRepository schedules;

    @Autowired
    private ScheduleFireRepository fires;

    @Autowired
    private JdbcTemplate jdbc;

    private WorkflowSchedule schedule(UUID owner, boolean active, Instant cursor) {
        UUID workflow = newWorkflow(owner, false, new NewWorkflowStep("only", "echo", null)).id();
        return schedules.upsert(UUID.randomUUID(), owner, workflow, "daily", null, null, LocalTime.of(8, 0), "UTC",
                active, active ? cursor : null, null, false, Instant.parse("1980-01-01T00:00:00Z"));
    }

    private static Instant year(int year, int hour) {
        return Instant.parse(year + "-01-01T" + String.format("%02d", hour) + ":00:00Z");
    }

    @Test
    void findDueReturnsOnlyActiveOverdueOldestFirstWithTieOnId() {
        UUID owner = newUser("repo-due").id();
        WorkflowSchedule late = schedule(owner, true, year(1991, 5));
        WorkflowSchedule early = schedule(owner, true, year(1991, 1));
        schedule(owner, false, null);
        schedule(owner, true, year(1991, 23));

        List<WorkflowSchedule> due = schedules.findDue(year(1991, 12), 10);

        assertThat(due).extracting(WorkflowSchedule::getId).containsExactly(early.getId(), late.getId());
    }

    @Test
    void findDueHonoursTheLimit() {
        UUID owner = newUser("repo-limit").id();
        schedule(owner, true, year(1992, 1));
        schedule(owner, true, year(1992, 2));
        schedule(owner, true, year(1992, 3));

        assertThat(schedules.findDue(year(1992, 12), 2)).hasSize(2);
    }

    @Test
    void claimMovesTheCursorOnlyWhenItIsUnchanged() {
        UUID owner = newUser("repo-claim").id();
        WorkflowSchedule row = schedule(owner, true, year(1993, 1));
        Instant next = year(1993, 8);

        assertThat(schedules.claim(row.getId(), year(1993, 2), next, Instant.now())).isZero();
        assertThat(schedules.claim(row.getId(), year(1993, 1), next, Instant.now())).isEqualTo(1);
        assertThat(schedules.claim(row.getId(), year(1993, 1), year(1993, 9), Instant.now())).isZero();
        assertThat(schedules.findById(row.getId()).orElseThrow().getNextRunAt()).isEqualTo(next);
    }

    @Test
    void claimRefusesAPausedRow() {
        UUID owner = newUser("repo-claim-paused").id();
        WorkflowSchedule row = schedule(owner, false, null);

        assertThat(schedules.claim(row.getId(), year(1994, 1), year(1994, 2), Instant.now())).isZero();
    }

    @Test
    void advanceIsTheSameConditionalWrite() {
        UUID owner = newUser("repo-advance").id();
        WorkflowSchedule row = schedule(owner, true, year(1995, 1));

        assertThat(schedules.advance(row.getId(), year(1995, 3), year(1995, 8), Instant.now())).isZero();
        assertThat(schedules.advance(row.getId(), year(1995, 1), year(1995, 8), Instant.now())).isEqualTo(1);
    }

    @Test
    void pauseRefusedRequiresTheClaimedCursorAndSetsStatusReasonAndClearsNextRun() {
        UUID owner = newUser("repo-pause").id();
        WorkflowSchedule row = schedule(owner, true, year(1996, 1));
        Instant now = Instant.now();

        assertThat(schedules.pauseRefused(row.getId(), year(1996, 7), "textInputOnly", now)).isZero();
        assertThat(schedules.pauseRefused(row.getId(), year(1996, 1), "textInputOnly", now)).isEqualTo(1);

        WorkflowSchedule paused = schedules.findById(row.getId()).orElseThrow();
        assertThat(paused.getStatus()).isEqualTo("paused");
        assertThat(paused.getPauseReason()).isEqualTo("textInputOnly");
        assertThat(paused.getNextRunAt()).isNull();
        assertThat(paused.getPausedAt()).isNotNull();
    }

    @Test
    void resumeClearsTheReason() {
        UUID owner = newUser("repo-resume").id();
        WorkflowSchedule row = schedule(owner, true, year(1997, 1));
        schedules.pauseRefused(row.getId(), year(1997, 1), "ruleInvalid", Instant.now());

        schedules.resume(owner, row.getWorkflowId(), "daily", null, null, LocalTime.of(8, 0), "UTC", year(1997, 8),
                Instant.now());

        WorkflowSchedule resumed = schedules.findById(row.getId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo("active");
        assertThat(resumed.getPauseReason()).isNull();
    }

    @Test
    void aMembersPauseHasNoReason() {
        UUID owner = newUser("repo-member-pause").id();
        WorkflowSchedule row = schedule(owner, true, year(1998, 1));

        schedules.pause(owner, row.getWorkflowId(), Instant.now());

        assertThat(schedules.findById(row.getId()).orElseThrow().getPauseReason()).isNull();
    }

    @Test
    void countOverdueCountsOnlyActiveRowsMoreThanFiveMinutesLate() {
        UUID owner = newUser("repo-overdue").id();
        schedule(owner, true, year(1999, 1));
        schedule(owner, false, null);
        schedule(owner, true, year(1999, 12));
        long before = schedules.countOverdue(year(1999, 6));

        assertThat(before).isGreaterThanOrEqualTo(1);
        assertThat(schedules.countOverdue(year(1999, 6)))
                .isLessThan(schedules.countOverdue(year(1999, 18)));
    }

    @Test
    void recordScheduledInsertsStartingWithTheSlotKeyAndASecondRecordForTheSlotThrows() {
        UUID owner = newUser("repo-record").id();
        WorkflowSchedule row = schedule(owner, true, year(2001, 1));
        Instant slot = year(2001, 1);

        int inserted = fires.recordScheduled(UUID.randomUUID(), row.getId(), owner, slot, "scheduled:k", Instant.now());

        assertThat(inserted).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT trigger, status, request_key FROM workflow_schedule_fire "
                + "WHERE schedule_id = ?", row.getId())).containsEntry("trigger", "scheduled")
                .containsEntry("status", "starting").containsEntry("request_key", "scheduled:k");
        assertThatThrownBy(() -> fires.recordScheduled(UUID.randomUUID(), row.getId(), owner, slot, "scheduled:k2",
                Instant.now())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void recordScheduledForADeletedScheduleInsertsNothing() {
        assertThat(fires.recordScheduled(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), year(2002, 1), "k",
                Instant.now())).isZero();
    }

    @Test
    void failStaleFailsOnlyScheduledStartingFiresOlderThanTheCutoffWithoutARun() {
        UUID owner = newUser("repo-stale").id();
        WorkflowSchedule row = schedule(owner, true, year(2003, 1));
        UUID oldNoRun = insertFire(owner, row, "scheduled", "starting", "stale-a", year(2003, 2));
        UUID oldWithRun = insertFire(owner, row, "scheduled", "starting", "stale-b", year(2003, 3));
        UUID oldManual = insertFire(owner, row, "manual", "starting", "stale-c", year(2003, 4));
        UUID oldStarted = insertFire(owner, row, "scheduled", "started", "stale-d", year(2003, 5));
        UUID fresh = insertFire(owner, row, "scheduled", "starting", "stale-e", year(2003, 20));
        workflowRunService.startRun(owner, row.getWorkflowId(), "x", null, null, null, false, "stale-b");

        List<StaleFire> failed = fires.failStale(year(2003, 12));

        assertThat(failed).extracting(StaleFire::id).containsExactly(oldNoRun);
        assertThat(failed.getFirst().ownerId()).isEqualTo(owner);
        assertThat(failed.getFirst().workflowId()).isEqualTo(row.getWorkflowId());
        assertThat(status(oldNoRun)).isEqualTo("failed");
        assertThat(status(oldWithRun)).isEqualTo("starting");
        assertThat(status(oldManual)).isEqualTo("starting");
        assertThat(status(oldStarted)).isEqualTo("started");
        assertThat(status(fresh)).isEqualTo("starting");
        assertThat(fires.failStale(year(2003, 12))).isEmpty();
    }

    @Test
    void healStartedMarksStartingFiresThatHaveARun() {
        UUID owner = newUser("repo-heal").id();
        WorkflowSchedule row = schedule(owner, true, year(2004, 1));
        UUID withRun = insertFire(owner, row, "scheduled", "starting", "heal-a", year(2004, 2));
        UUID withoutRun = insertFire(owner, row, "scheduled", "starting", "heal-b", year(2004, 3));
        workflowRunService.startRun(owner, row.getWorkflowId(), "x", null, null, null, false, "heal-a");

        fires.healStarted();

        assertThat(status(withRun)).isEqualTo("started");
        assertThat(status(withoutRun)).isEqualTo("starting");
    }

    private UUID insertFire(UUID owner, WorkflowSchedule row, String trigger, String status, String key, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_schedule_fire (id, owner_id, workflow_id, schedule_id, trigger, "
                + "scheduled_at, status, request_key, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", id, owner,
                row.getWorkflowId(), row.getId(), trigger, Timestamp.from(at), status, key, Timestamp.from(at));
        return id;
    }

    private String status(UUID fire) {
        return jdbc.queryForObject("SELECT status FROM workflow_schedule_fire WHERE id = ?", String.class, fire);
    }
}

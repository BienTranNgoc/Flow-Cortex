package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.schedule.ScheduleService;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The schedule tick against the real schema and start path: the cluster job is called directly (the runner is
 * off in tests), with schedules switched on. The app context is shared with {@link SchedulesEndpointsIT}.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
@Import(SchedulesEndpointsIT.Clocks.class)
class ScheduleTickIT extends AbstractWorkflowModuleIT {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkflowScheduleRepository schedules;

    @Autowired
    private ScheduleService scheduleService;

    @Autowired
    private List<ClusterJob> clusterJobs;

    private ClusterJob tickJob() {
        return clusterJobs.stream().filter(job -> "workflow.schedule-tick".equals(job.name())).findFirst()
                .orElseThrow(() -> new AssertionError("workflow.schedule-tick is not registered"));
    }

    private UUID echoWorkflow(UUID owner, boolean shared) {
        return newWorkflow(owner, shared, new NewWorkflowStep("only", "echo", null)).id();
    }

    /** An active (or paused) daily schedule whose next fire is {@code cursor}. */
    private UUID schedule(UUID owner, UUID workflow, boolean active, Instant cursor) {
        Instant now = Instant.now();
        WorkflowSchedule row = schedules.upsert(UUID.randomUUID(), owner, workflow, "daily", null, null,
                LocalTime.of(8, 0), "Asia/Ho_Chi_Minh", active, active ? cursor : null, "hello", false, now);
        return row.getId();
    }

    private static Instant overdue(Duration by) {
        return Instant.now().minus(by).truncatedTo(ChronoUnit.MICROS);
    }

    private long fires(UUID schedule) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_schedule_fire WHERE schedule_id = ?", Long.class,
                schedule);
    }

    private List<Map<String, Object>> runsOf(UUID owner) {
        return jdbc.queryForList("SELECT request_key, input FROM workflow_run WHERE owner_id = ?", owner);
    }

    private Map<String, Object> scheduleRow(UUID schedule) {
        return jdbc.queryForMap("SELECT status, next_run_at, pause_reason FROM workflow_schedule WHERE id = ?",
                schedule);
    }

    private Instant nextRunAt(UUID schedule) {
        return ((Timestamp) scheduleRow(schedule).get("next_run_at")).toInstant();
    }

    private long notifications(UUID member, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND type = ?", Long.class,
                member, type);
    }

    @Test
    void tickJobIsRegisteredWithOneMinuteAndFiveMinuteLease() {
        ClusterJob job = tickJob();

        assertThat(job.interval()).isEqualTo(Duration.ofMinutes(1));
        assertThat(job.lease()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void anOverdueScheduleStartsOneRunAsItsOwnerAndMovesPastTheMissedSlots() {
        UUID owner = newUser("tick-fire").id();
        UUID workflow = echoWorkflow(owner, false);
        Instant cursor = overdue(Duration.ofDays(3));
        UUID schedule = schedule(owner, workflow, true, cursor);

        tickJob().run();

        List<Map<String, Object>> runs = runsOf(owner);
        assertThat(runs).singleElement().satisfies(run -> {
            assertThat((String) run.get("request_key")).startsWith("scheduled:" + schedule + ":");
            assertThat(run.get("input")).isEqualTo("hello");
        });
        Map<String, Object> fire = jdbc.queryForMap(
                "SELECT trigger, status, scheduled_at FROM workflow_schedule_fire WHERE schedule_id = ?", schedule);
        assertThat(fire).containsEntry("trigger", "scheduled").containsEntry("status", "started");
        assertThat(((Timestamp) fire.get("scheduled_at")).toInstant()).isEqualTo(cursor);
        assertThat(scheduleRow(schedule)).containsEntry("status", "active");
        assertThat(nextRunAt(schedule)).isAfter(Instant.now()).isBefore(Instant.now().plus(Duration.ofHours(25)));
    }

    @Test
    void onlyActiveOverdueRowsAreHandled() {
        UUID owner = newUser("tick-only-active").id();
        UUID pausedWorkflow = echoWorkflow(owner, false);
        UUID futureWorkflow = echoWorkflow(owner, false);
        UUID paused = schedule(owner, pausedWorkflow, false, null);
        UUID future = schedule(owner, futureWorkflow, true, Instant.now().plus(Duration.ofHours(2)));

        tickJob().run();

        assertThat(fires(paused)).isZero();
        assertThat(fires(future)).isZero();
        assertThat(runsOf(owner)).isEmpty();
    }

    @Test
    void twoPassesAtOnceStartOneRun() throws Exception {
        UUID owner = newUser("tick-concurrent").id();
        UUID schedule = schedule(owner, echoWorkflow(owner, false), true, overdue(Duration.ofHours(2)));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<?>> passes = List.of(
                    pool.submit(() -> {
                        go.await();
                        tickJob().run();
                        return null;
                    }),
                    pool.submit(() -> {
                        go.await();
                        tickJob().run();
                        return null;
                    }));
            go.countDown();
            for (Future<?> pass : passes) {
                pass.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(runsOf(owner)).hasSize(1);
        assertThat(fires(schedule)).isEqualTo(1);
    }

    @Test
    void aSlotThatAlreadyHasAFireIsNotFiredAgain() {
        UUID owner = newUser("tick-slot").id();
        Instant slot = overdue(Duration.ofHours(1));
        UUID schedule = schedule(owner, echoWorkflow(owner, false), true, slot);
        tickJob().run();
        Instant firstNext = nextRunAt(schedule);
        // A restored backup puts the same overdue slot back; the key and the unique slot index refuse a second run.
        jdbc.update("UPDATE workflow_schedule SET next_run_at = ? WHERE id = ?", Timestamp.from(slot), schedule);

        tickJob().run();

        assertThat(runsOf(owner)).hasSize(1);
        assertThat(fires(schedule)).isEqualTo(1);
        assertThat(nextRunAt(schedule)).isEqualTo(firstNext);
    }

    @Test
    void aSuspendedOwnerGetsNoRunNoFireAndTheCursorMoves() {
        UUID owner = newUser("tick-suspended").id();
        UUID schedule = schedule(owner, echoWorkflow(owner, false), true, overdue(Duration.ofHours(3)));
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE id = ?", owner);

        tickJob().run();

        assertThat(runsOf(owner)).isEmpty();
        assertThat(fires(schedule)).isZero();
        assertThat(scheduleRow(schedule)).containsEntry("status", "active");
        assertThat(nextRunAt(schedule)).isAfter(Instant.now());
        assertThat(notifications(owner, "schedule_failed") + notifications(owner, "schedule_paused")).isZero();
    }

    @Test
    void anOwnerInDeletionGraceGetsNoRunAndKeepsTheScheduleActive() {
        UUID owner = newUser("tick-deleting").id();
        UUID schedule = schedule(owner, echoWorkflow(owner, false), true, overdue(Duration.ofHours(3)));
        Instant now = Instant.now();
        jdbc.update("UPDATE app_user SET deletion_requested_at = ?, deletion_scheduled_at = ? WHERE id = ?",
                Timestamp.from(now), Timestamp.from(now.plus(30, ChronoUnit.DAYS)), owner);

        tickJob().run();

        assertThat(runsOf(owner)).isEmpty();
        assertThat(fires(schedule)).isZero();
        assertThat(scheduleRow(schedule)).containsEntry("status", "active");
    }

    @Test
    void aWorkflowMadePrivateFailsTheFirePausesTheScheduleAndRingsOneBell() {
        UUID author = newUser("tick-author").id();
        UUID member = newUser("tick-member").id();
        UUID workflow = echoWorkflow(author, true);
        UUID schedule = schedule(member, workflow, true, overdue(Duration.ofHours(2)));
        jdbc.update("UPDATE workflow SET visibility = 'private', is_shared = false WHERE id = ?", workflow);

        tickJob().run();

        assertThat(runsOf(member)).isEmpty();
        assertThat(scheduleRow(schedule)).containsEntry("status", "paused")
                .containsEntry("pause_reason", "workflowUnavailable").containsEntry("next_run_at", null);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_schedule_fire WHERE schedule_id = ?",
                String.class, schedule)).isEqualTo("failed");
        assertThat(scheduleService.get(member, workflow).pauseReason()).isEqualTo("workflowUnavailable");
        await().atMost(WAIT).untilAsserted(() -> assertThat(notifications(member, "schedule_paused")).isEqualTo(1));
        assertThat(jdbc.queryForObject("SELECT body_code FROM notification WHERE user_id = ? AND type = ?",
                String.class, member, "schedule_paused"))
                .isEqualTo("notification.schedule.paused.workflowUnavailable.body");
    }

    @Test
    void anIncompleteWorkflowPausesWorkflowIncomplete() {
        UUID owner = newUser("tick-incomplete").id();
        UUID workflow = echoWorkflow(owner, false);
        UUID schedule = schedule(owner, workflow, true, overdue(Duration.ofHours(2)));
        jdbc.update("DELETE FROM workflow_step WHERE workflow_id = ?", workflow);

        tickJob().run();

        assertThat(scheduleRow(schedule)).containsEntry("status", "paused")
                .containsEntry("pause_reason", "workflowIncomplete");
        await().atMost(WAIT).untilAsserted(() -> assertThat(notifications(owner, "schedule_paused")).isEqualTo(1));
    }

    @Test
    void aRuleWithAnUnknownZonePausesRuleInvalidWithOneBellAndTheNextRowIsHandled() {
        UUID owner = newUser("tick-bad-rule").id();
        UUID badWorkflow = echoWorkflow(owner, false);
        UUID bad = schedule(owner, badWorkflow, true, overdue(Duration.ofHours(4)));
        jdbc.update("UPDATE workflow_schedule SET time_zone = 'Mars/Olympus' WHERE id = ?", bad);
        UUID other = newUser("tick-after-bad").id();
        UUID good = schedule(other, echoWorkflow(other, false), true, overdue(Duration.ofHours(3)));

        tickJob().run();

        assertThat(scheduleRow(bad)).containsEntry("status", "paused").containsEntry("pause_reason", "ruleInvalid")
                .containsEntry("next_run_at", null);
        assertThat(fires(bad)).isZero();
        await().atMost(WAIT).untilAsserted(() -> assertThat(notifications(owner, "schedule_paused")).isEqualTo(1));
        assertThat(runsOf(other)).hasSize(1);
        assertThat(fires(good)).isEqualTo(1);
    }

    @Test
    void anInactiveOwnerWithAnUnknownZoneIsPausedWithNoBellInsteadOfStayingDue() {
        UUID owner = newUser("tick-bad-rule-suspended").id();
        UUID schedule = schedule(owner, echoWorkflow(owner, false), true, overdue(Duration.ofHours(4)));
        jdbc.update("UPDATE workflow_schedule SET time_zone = 'Mars/Olympus' WHERE id = ?", schedule);
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE id = ?", owner);

        tickJob().run();

        assertThat(scheduleRow(schedule)).containsEntry("status", "paused")
                .containsEntry("pause_reason", "ruleInvalid");
        assertThat(fires(schedule)).isZero();
        assertThat(notifications(owner, "schedule_paused")).isZero();
    }

    @Test
    void resumeStaysRefusedWhileTheWorkflowIsPrivateAndTheReasonIsKept() {
        UUID author = newUser("tick-resume-author").id();
        UUID member = newUser("tick-resume-member").id();
        UUID workflow = echoWorkflow(author, true);
        UUID schedule = schedule(member, workflow, true, overdue(Duration.ofHours(2)));
        jdbc.update("UPDATE workflow SET visibility = 'private', is_shared = false WHERE id = ?", workflow);
        tickJob().run();

        assertThatThrownBy(() -> scheduleService.resume(member, workflow))
                .isInstanceOf(com.flowcortex.shared.web.NotFoundException.class);

        assertThat(scheduleRow(schedule)).containsEntry("status", "paused")
                .containsEntry("pause_reason", "workflowUnavailable");
    }

    @Test
    void aPauseReasonIsClearedByTheMembersOwnWrites() {
        UUID owner = newUser("tick-clear").id();
        UUID workflow = echoWorkflow(owner, false);
        UUID schedule = schedule(owner, workflow, true, overdue(Duration.ofHours(2)));
        jdbc.update("UPDATE workflow_schedule SET status = 'paused', paused_at = now(), next_run_at = NULL, "
                + "pause_reason = 'textInputOnly' WHERE id = ?", schedule);

        schedules.upsert(UUID.randomUUID(), owner, workflow, "daily", null, null, LocalTime.of(9, 0), "UTC", false,
                null, null, false, Instant.now());

        assertThat(scheduleRow(schedule)).containsEntry("pause_reason", null);
    }

    @Test
    void aStartingFireOlderThanTenMinutesWithoutARunFailsAsStartInterruptedWithOneBell() {
        UUID owner = newUser("tick-stale").id();
        UUID workflow = echoWorkflow(owner, false);
        UUID schedule = schedule(owner, workflow, true, Instant.now().plus(Duration.ofHours(5)));
        UUID fire = UUID.randomUUID();
        insertFire(fire, owner, workflow, schedule, "scheduled:" + schedule + ":1", Instant.now().minus(20,
                ChronoUnit.MINUTES));

        tickJob().run();
        tickJob().run();

        Map<String, Object> row = jdbc.queryForMap("SELECT status, error_code FROM workflow_schedule_fire WHERE id = ?",
                fire);
        assertThat(row).containsEntry("status", "failed").containsEntry("error_code", "startInterrupted");
        await().atMost(WAIT).untilAsserted(() -> assertThat(notifications(owner, "schedule_failed")).isEqualTo(1));
    }

    @Test
    void aStartingFireWithARunIsHealedToStartedWithoutABell() {
        UUID owner = newUser("tick-heal").id();
        UUID workflow = echoWorkflow(owner, false);
        UUID schedule = schedule(owner, workflow, true, Instant.now().plus(Duration.ofHours(5)));
        String key = "scheduled:" + schedule + ":2";
        workflowRunService.startRun(owner, workflow, "x", null, null, null, false, key);
        UUID fire = UUID.randomUUID();
        insertFire(fire, owner, workflow, schedule, key, Instant.now().minus(20, ChronoUnit.MINUTES));

        tickJob().run();

        assertThat(jdbc.queryForObject("SELECT status FROM workflow_schedule_fire WHERE id = ?", String.class, fire))
                .isEqualTo("started");
        assertThat(notifications(owner, "schedule_failed")).isZero();
    }

    @Test
    void aFreshStartingFireAndAManualOneAreUntouched() {
        UUID owner = newUser("tick-untouched").id();
        UUID workflow = echoWorkflow(owner, false);
        UUID schedule = schedule(owner, workflow, true, Instant.now().plus(Duration.ofHours(5)));
        UUID fresh = UUID.randomUUID();
        UUID manual = UUID.randomUUID();
        insertFire(fresh, owner, workflow, schedule, "scheduled:" + schedule + ":3", Instant.now());
        jdbc.update("INSERT INTO workflow_schedule_fire (id, owner_id, workflow_id, schedule_id, trigger, "
                + "scheduled_at, status, request_key, created_at) VALUES (?, ?, ?, ?, 'manual', now(), 'starting', "
                + "?, ?)", manual, owner, workflow, schedule, "schedule:" + manual,
                Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)));

        tickJob().run();

        assertThat(jdbc.queryForObject("SELECT status FROM workflow_schedule_fire WHERE id = ?", String.class, fresh))
                .isEqualTo("starting");
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_schedule_fire WHERE id = ?", String.class, manual))
                .isEqualTo("starting");
    }

    private void insertFire(UUID id, UUID owner, UUID workflow, UUID schedule, String key, Instant createdAt) {
        jdbc.update("INSERT INTO workflow_schedule_fire (id, owner_id, workflow_id, schedule_id, trigger, "
                + "scheduled_at, status, request_key, created_at) VALUES (?, ?, ?, ?, 'scheduled', ?, 'starting', ?, ?)",
                id, owner, workflow, schedule, Timestamp.from(createdAt), key, Timestamp.from(createdAt));
    }
}

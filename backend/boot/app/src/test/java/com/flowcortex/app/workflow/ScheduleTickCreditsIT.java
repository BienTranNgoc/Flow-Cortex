package com.flowcortex.app.workflow;

import static com.flowcortex.app.workflow.SchedulesEndpointsIT.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Scheduled runs with credits switched on: zero-balance refusal keeps the schedule active and rings one bell,
 * while a funded owner starts one run, deducts real credits and stays idempotent on repeat ticks for the same slot.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.credits.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
@Import(SchedulesEndpointsIT.Clocks.class)
class ScheduleTickCreditsIT extends AbstractWorkflowHttpIT {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkflowScheduleRepository schedules;

    @Autowired
    private List<ClusterJob> clusterJobs;

    @Test
    void zeroBalanceFailsTheFireKeepsTheScheduleAndRingsOneBellInBothLanguages() {
        UserView member = newUser("tick-credits");
        awaitWallet(member.id());
        jdbc.update("UPDATE credit_wallet SET balance = 0 WHERE user_id = ?", member.id());
        UUID workflow = newWorkflow(member.id(), false, new NewWorkflowStep("only", "echo", null)).id();
        UUID schedule = schedules.upsert(UUID.randomUUID(), member.id(), workflow, "daily", null, null,
                LocalTime.of(8, 0), "Asia/Ho_Chi_Minh", true,
                Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS), "hello", false,
                Instant.now()).getId();

        tick().run();
        tick().run();

        assertThat(jdbc.queryForMap("SELECT status, pause_reason FROM workflow_schedule WHERE id = ?", schedule))
                .containsEntry("status", "active").containsEntry("pause_reason", null);
        assertThat(jdbc.queryForMap("SELECT status, error_code FROM workflow_schedule_fire WHERE schedule_id = ?",
                schedule)).containsEntry("status", "failed").containsEntry("error_code", "INSUFFICIENT_CREDITS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflow)).isZero();
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM notification WHERE user_id = ? AND type = 'schedule_failed'", Long.class,
                member.id())).isEqualTo(1));
        String token = loginAs(member);
        assertThat(firstTitle(token, "en")).isEqualTo("A scheduled run did not start");
        assertThat(firstTitle(token, "vi")).isEqualTo("Một lượt chạy theo lịch chưa được bắt đầu");
    }

    @Test
    void positiveBalanceStartsOneRunDeductsCreditsAndStaysIdempotentOnRepeatSlotTick() {
        UserView member = newUser("tick-credits-funded");
        awaitWallet(member.id());
        long startingBalance = 100L;
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", startingBalance, member.id());
        UUID workflow = newWorkflow(member.id(), false, new NewWorkflowStep("only", "echo", null)).id();
        String token = loginAs(member);
        ResponseEntity<Map> estimate = call(restTemplate, HttpMethod.GET,
                "/api/v1/workflows/" + workflow + "/estimate", token, null, null);
        assertThat(estimate.getStatusCode()).isEqualTo(HttpStatus.OK);
        long expectedCost = ((Number) estimate.getBody().get("totalCredits")).longValue();
        assertThat(expectedCost).isPositive();

        Instant slot = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        UUID schedule = schedules.upsert(UUID.randomUUID(), member.id(), workflow, "daily", null, null,
                LocalTime.of(8, 0), "Asia/Ho_Chi_Minh", true, slot, "hello", true, Instant.now()).getId();

        tick().run();

        List<Map<String, Object>> runs = jdbc.queryForList(
                "SELECT id, request_key FROM workflow_run WHERE workflow_id = ?", workflow);
        assertThat(runs).hasSize(1);
        UUID runId = (UUID) runs.getFirst().get("id");
        String requestKey = (String) runs.getFirst().get("request_key");
        assertThat(requestKey).startsWith("scheduled:" + schedule + ":");

        RunView finished = awaitTerminal(member.id(), runId);
        assertThat(finished.status()).isEqualTo("completed");

        Map<String, Object> fire = jdbc.queryForMap(
                "SELECT trigger, status, request_key FROM workflow_schedule_fire WHERE schedule_id = ?", schedule);
        assertThat(fire).containsEntry("trigger", "scheduled").containsEntry("status", "started")
                .containsEntry("request_key", requestKey);
        assertThat(jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id())).isEqualTo(startingBalance - expectedCost);
        assertThat(jdbc.queryForList("SELECT amount FROM credit_ledger WHERE run_id = ? AND kind = 'debit'",
                Long.class, runId)).containsExactly(expectedCost);

        ResponseEntity<Map> runRead = call(restTemplate, HttpMethod.GET, "/api/v1/runs/" + runId, token, null, null);
        assertThat(runRead.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) runRead.getBody().get("chargedCredits")).longValue()).isEqualTo(expectedCost);

        // Repeat tick normally and with the same due slot restored must not create a second run or charge.
        tick().run();
        jdbc.update("UPDATE workflow_schedule SET next_run_at = ? WHERE id = ?", Timestamp.from(slot), schedule);
        tick().run();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflow)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_schedule_fire WHERE schedule_id = ?", Long.class,
                schedule)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id())).isEqualTo(startingBalance - expectedCost);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE run_id = ? AND kind = 'debit'",
                Long.class, runId)).isEqualTo(1);
    }

    private String firstTitle(String token, String language) {
        ResponseEntity<Map> page = call(restTemplate, HttpMethod.GET, "/api/v1/notifications", token, null, language);
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.getBody().get("items");
        return (String) items.stream().filter(item -> "schedule_failed".equals(item.get("type"))).findFirst()
                .orElseThrow().get("title");
    }

    private ClusterJob tick() {
        return clusterJobs.stream().filter(job -> "workflow.schedule-tick".equals(job.name())).findFirst()
                .orElseThrow(() -> new AssertionError("workflow.schedule-tick is not registered"));
    }

    /** The signup grant runs after the account commits, on another thread; it creates the wallet. */
    private void awaitWallet(UUID userId) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, userId)).isEqualTo(1));
    }
}

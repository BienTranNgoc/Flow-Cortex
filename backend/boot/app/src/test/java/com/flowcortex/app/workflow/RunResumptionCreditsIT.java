package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The credit check of {@code POST /api/v1/runs/{id}/steps/{stepId}/retry|execute} (spec R-185) with credits on.
 * {@code echo} costs 10 here, set on the seeded {@code rate_card} row as {@code CreditsIT} does. Failed runs
 * are seeded with SQL, so only the check in front of the re-arm is under test.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.workflow.cancel.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class RunResumptionCreditsIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    private JdbcTemplate jdbc;

    record StepBody(Boolean acknowledgeCost) {
    }

    record CreditsProblem(int status, String detail, String code, Long balance, Long required, Long shortfall) {
    }

    record Problem(int status, String detail, String code) {
    }

    @BeforeEach
    void priceEchoAtTen() {
        setSeededPrice("echo", 10);
    }

    @AfterEach
    void restoreTheSeededPrice() {
        setSeededPrice("echo", 1);
    }

    @Test
    void aZeroBalanceRefusesRetryWithOrWithoutTheAcknowledgementAndTheStepStaysFailed() {
        UserView owner = memberWithBalance("resume-zero", 0);
        String token = loginAs(owner);
        UUID runId = seedFailedRun(owner);
        UUID stepId = stepId(runId);

        ResponseEntity<CreditsProblem> plain = post(path(runId, stepId, "retry"), token, null, CreditsProblem.class);
        ResponseEntity<CreditsProblem> acknowledged = post(path(runId, stepId, "retry"), token, new StepBody(true),
                CreditsProblem.class);

        assertThat(plain.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(acknowledged.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(acknowledged.getBody().code()).isEqualTo("INSUFFICIENT_CREDITS");
        assertThat(acknowledged.getBody().balance()).isZero();
        assertThat(stepRow(stepId)).containsEntry("status", "error").containsEntry("attempt", 1);
        assertThat(runStatus(runId)).isEqualTo("error");
        assertThat(balance(owner)).isZero();
    }

    @Test
    void aBalanceBelowTheStepWithoutTheAcknowledgementIsRefusedWithTheShortfall() {
        UserView owner = memberWithBalance("resume-short", 5);
        String token = loginAs(owner);
        UUID runId = seedFailedRun(owner);
        UUID stepId = stepId(runId);

        ResponseEntity<CreditsProblem> response = post(path(runId, stepId, "retry"), token, null,
                CreditsProblem.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(response.getBody().code()).isEqualTo("INSUFFICIENT_CREDITS");
        assertThat(response.getBody().balance()).isEqualTo(5);
        assertThat(response.getBody().required()).isEqualTo(10);
        assertThat(response.getBody().shortfall()).isEqualTo(5);
        assertThat(stepRow(stepId)).containsEntry("status", "error").containsEntry("attempt", 1);
        assertThat(runStatus(runId)).isEqualTo("error");
    }

    @Test
    void aBalanceBelowTheStepWithTheAcknowledgementReArmsTheStepAsTheNextAttempt() {
        UserView owner = memberWithBalance("resume-ack", 5);
        String token = loginAs(owner);
        UUID runId = seedFailedRun(owner);
        UUID stepId = stepId(runId);

        ResponseEntity<RunResponseView> response = post(path(runId, stepId, "retry"), token, new StepBody(true),
                RunResponseView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        await().atMost(TIMEOUT).until(() -> ((Number) stepRow(stepId).get("attempt")).intValue() == 2);
    }

    @Test
    void executingAResetStepWithAZeroBalanceIsRefusedAndTheStepStaysPending() {
        UserView owner = memberWithBalance("resume-exec", 100);
        String token = loginAs(owner);
        UUID runId = seedFailedRun(owner);
        UUID stepId = stepId(runId);
        ResponseEntity<RunResponseView> reset = post(path(runId, stepId, "reset"), token, null,
                RunResponseView.class);
        assertThat(reset.getStatusCode()).isEqualTo(HttpStatus.OK);
        jdbc.update("UPDATE credit_wallet SET balance = 0 WHERE user_id = ?", owner.id());

        ResponseEntity<CreditsProblem> executed = post(path(runId, stepId, "execute"), token, null,
                CreditsProblem.class);

        assertThat(executed.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(executed.getBody().code()).isEqualTo("INSUFFICIENT_CREDITS");
        assertThat(stepRow(stepId)).containsEntry("status", "pending");
        assertThat(runStatus(runId)).isEqualTo("error");
    }

    @Test
    void theStateRefusalWinsOverTheCreditCheck() {
        UserView owner = memberWithBalance("resume-state", 0);
        String token = loginAs(owner);
        UUID runId = seedRun(owner, "completed", "completed", null);
        UUID stepId = stepId(runId);

        ResponseEntity<Problem> response = post(path(runId, stepId, "retry"), token, new StepBody(true),
                Problem.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().detail()).isEqualTo("Only a failed run can have its step retried or reset");
        assertThat(runStatus(runId)).isEqualTo("completed");
    }

    @Test
    void anotherMembersRunIsNotFoundEvenWithABody() {
        UserView owner = memberWithBalance("resume-owner", 100);
        String strangerToken = loginAs(memberWithBalance("resume-stranger", 0));
        UUID runId = seedFailedRun(owner);
        UUID stepId = stepId(runId);

        for (String operation : new String[] {"retry", "execute"}) {
            ResponseEntity<Problem> response = post(path(runId, stepId, operation), strangerToken,
                    new StepBody(true), Problem.class);

            assertThat(response.getStatusCode()).as(operation).isEqualTo(HttpStatus.NOT_FOUND);
        }
        assertThat(stepRow(stepId)).containsEntry("status", "error").containsEntry("attempt", 1);
    }

    @Test
    void aVietnameseCallerGetsTheVietnameseCreditsRefusal() {
        UserView owner = memberWithBalance("resume-vi", 5);
        String token = loginAs(owner);
        UUID runId = seedFailedRun(owner);
        UUID stepId = stepId(runId);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "vi");

        ResponseEntity<CreditsProblem> response = restTemplate.exchange(path(runId, stepId, "retry"),
                HttpMethod.POST, new HttpEntity<>(null, headers), CreditsProblem.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(response.getBody().detail())
                .isEqualTo("Không đủ credit: bạn có 5, lượt chạy này cần 10 (thiếu 5).");
    }

    private static String path(UUID runId, UUID stepId, String operation) {
        return "/api/v1/runs/" + runId + "/steps/" + stepId + "/" + operation;
    }

    private void setSeededPrice(String ref, int credits) {
        int updated = jdbc.update("UPDATE rate_card SET credits_per_unit = ? WHERE rate_card_ref = ? "
                + "AND effective_to IS NULL", credits, ref);
        assertThat(updated).as("seeded open rate_card row of %s", ref).isEqualTo(1);
    }

    private UserView memberWithBalance(String prefix, long balance) {
        UserView member = newUser(prefix);
        await().atMost(TIMEOUT).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, member.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    private long balance(UserView member) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, member.id());
    }

    private UUID stepId(UUID runId) {
        return jdbc.queryForObject("SELECT id FROM run_step WHERE run_id = ? AND step_order = 1", UUID.class, runId);
    }

    private Map<String, Object> stepRow(UUID stepId) {
        return jdbc.queryForMap("SELECT status, attempt FROM run_step WHERE id = ?", stepId);
    }

    private String runStatus(UUID runId) {
        return jdbc.queryForObject("SELECT status FROM workflow_run WHERE id = ?", String.class, runId);
    }

    private UUID seedFailedRun(UserView owner) {
        return seedRun(owner, "error", "error", "INSUFFICIENT_CREDITS");
    }

    /** A run of one echo step, both in the given states; {@code errorCode} is set on the step when it failed. */
    private UUID seedRun(UserView owner, String runStatus, String stepStatus, String errorCode) {
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        UUID runId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, error_message, "
                + "started_at, finished_at) VALUES (?, ?, ?, ?, 'in', ?, ?, ?)", runId, workflow.id(), owner.id(),
                runStatus, "error".equals(runStatus) ? "failed" : null, now, now);
        boolean completed = "completed".equals(stepStatus);
        jdbc.update("INSERT INTO run_step (id, run_id, step_order, type, status, input, output, error_code, "
                + "error_message, started_at, finished_at) VALUES (?, ?, 1, 'echo', ?, 'in', ?, ?, ?, ?, ?)",
                UUID.randomUUID(), runId, stepStatus, completed ? "carried" : null, errorCode,
                errorCode == null ? null : "failed", now, now);
        return runId;
    }
}

package com.flowcortex.app.workflow;

import static com.flowcortex.app.workflow.SchedulesEndpointsIT.call;
import static com.flowcortex.app.workflow.SchedulesEndpointsIT.schedulePath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import jakarta.validation.ConstraintViolationException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
 * The catalog's capability switch at every gate of the workflow module, over the real routes: the save refusal,
 * the start refusal and its siblings (run retry, step retry, schedule fire, a {@code workflow.call} child), and
 * the one thing the switch leaves alone, a run that already started. The switch itself goes through the admin
 * route, so the snapshot the gates read is the one the write reloads; the refresh interval is pushed out of the
 * test's reach so only that reload can explain what is read.
 *
 * <p>The admin user a test signs in as also owns the workflows, so one token does both.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.llm.catalog.refresh-interval=PT1H",
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.workflow.cancel.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class CatalogGatesIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String CAPABILITIES = "/api/v1/admin/ai/capabilities";
    private static final String VIDEO = "generate_video";
    private static final String SWITCHED_OFF = "CAPABILITY_SWITCHED_OFF";
    private static final String VIETNAMESE = "vi";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ModelCatalog catalog;

    private UserView owner;
    private String token;

    @BeforeEach
    void signIn() {
        owner = newUser("catalog-gates");
        token = loginAs(owner);
    }

    @AfterEach
    void switchEverythingBackOn() {
        switchCapability("echo", true);
        switchCapability(VIDEO, true);
    }

    @Test
    void aStepOfASwitchedOffTypeIsRefusedAtStepsTypeAndNothingIsStored() {
        switchCapability(VIDEO, false);

        assertThatThrownBy(() -> newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", VIDEO, null)))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[1].type"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow WHERE owner_id = ?", Long.class, owner.id()))
                .isZero();

        WorkflowView draft = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null));
        ResponseEntity<Map> english = appendStep(draft.id(), VIDEO, null);
        ResponseEntity<Map> vietnamese = appendStep(draft.id(), VIDEO, VIETNAMESE);

        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) english.getBody().get("errors")).containsOnlyKeys("steps[1].type");
        assertThat(((Map<String, Object>) english.getBody().get("errors")).get("steps[1].type").toString())
                .contains("switched off").contains(VIDEO);
        assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((Map<String, Object>) vietnamese.getBody().get("errors")).get("steps[1].type").toString())
                .contains("Loại bước " + VIDEO);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_step WHERE workflow_id = ?", Long.class,
                draft.id())).isOne();
    }

    @Test
    void startingAStoredWorkflowHoldingTheStepIsRefusedUnderItsStepAndCreatesNoRun() {
        WorkflowView workflow = videoWorkflow();
        switchCapability(VIDEO, false);

        ResponseEntity<Map> english = start(workflow.id(), null);
        ResponseEntity<Map> vietnamese = start(workflow.id(), VIETNAMESE);

        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(english.getBody()).containsEntry("code", SWITCHED_OFF);
        assertThat((Map<String, Object>) english.getBody().get("errors")).containsOnlyKeys("step2");
        assertThat(((Map<String, Object>) english.getBody().get("errors")).get("step2").toString())
                .contains("switched off").contains(VIDEO);
        assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(((Map<String, Object>) vietnamese.getBody().get("errors")).get("step2").toString())
                .contains("Bước 2").contains("năng lực " + VIDEO);
        assertThat(runCount(workflow.id())).isZero();
    }

    @Test
    void aRunRetryThatReExecutesOnlyUnaffectedStepsIsNotRefusedButARetryOfTheStepIs() {
        WorkflowView workflow = videoWorkflow();
        UUID tailFailed = insertRun(workflow, "error");
        insertStep(tailFailed, 1, "echo", "completed", null);
        insertStep(tailFailed, 2, VIDEO, "completed", null);
        insertStep(tailFailed, 3, "echo", "error", "lease_expired");
        UUID videoFailed = insertRun(workflow, "error");
        insertStep(videoFailed, 1, "echo", "completed", null);
        UUID failedVideoStep = insertStep(videoFailed, 2, VIDEO, "error", "lease_expired");
        insertStep(videoFailed, 3, "echo", "pending", null);
        switchCapability(VIDEO, false);

        ResponseEntity<Map> tail = call(restTemplate, HttpMethod.POST, "/api/v1/runs/" + tailFailed + "/retry", token,
                null, null);
        ResponseEntity<Map> step = call(restTemplate, HttpMethod.POST,
                "/api/v1/runs/" + videoFailed + "/steps/" + failedVideoStep + "/retry", token, null, null);

        assertThat(tail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(step.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(step.getBody()).containsEntry("code", SWITCHED_OFF);
        assertThat((Map<String, Object>) step.getBody().get("errors")).containsOnlyKeys("step2");
        assertThat(workflowRunService.getRun(owner.id(), videoFailed).status()).isEqualTo("error");
    }

    @Test
    void aRunStartedBeforeTheSwitchContinuesAfterIt() {
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("draft", "echo", null),
                new NewWorkflowStep("review", "APPROVAL_CHECKPOINT", null),
                new NewWorkflowStep("publish", "echo", null));
        UUID runId = workflowRunService.startRun(owner.id(), workflow.id(), "hello").id();
        pollUntil(owner.id(), runId, run -> "waiting_approval".equals(run.status()), TIMEOUT);

        switchCapability("echo", false);
        ResponseEntity<Map> newStart = start(workflow.id(), null);
        ResponseEntity<Map> approved = call(restTemplate, HttpMethod.POST,
                "/api/v1/review-tasks/" + pendingReviewTask(runId) + "/approve", token, null, null);

        assertThat(newStart.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView finished = pollUntil(owner.id(), runId, run -> "completed".equals(run.status()), TIMEOUT);
        assertThat(finished.steps().get(2).output()).isEqualTo("hello");
    }

    @Test
    void aRunningParentCallingAWorkflowWithTheSwitchedOffStepFailsTheCallingStep() {
        WorkflowView child = videoWorkflow();
        WorkflowView parent = newWorkflow(owner.id(), false, new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("call", "workflow.call", null, "{\"workflowId\":\"" + child.id() + "\"}"));
        switchCapability(VIDEO, false);

        RunView run = pollUntil(owner.id(), workflowRunService.startRun(owner.id(), parent.id(), "x").id(),
                view -> !"running".equals(view.status()), TIMEOUT);

        assertThat(run.status()).isEqualTo("error");
        assertThat(run.steps().get(1).errorCode()).isEqualTo("workflow_call_child_capability_off");
        assertThat(runCount(child.id())).isZero();
    }

    @Test
    void aScheduleFireOfTheWorkflowRecordsTheRefusalAndStartsNothing() {
        WorkflowView workflow = videoWorkflow();
        ResponseEntity<Map> scheduled = call(restTemplate, HttpMethod.PUT, schedulePath(workflow.id()), token,
                Map.of("frequency", "daily", "time", "08:00", "active", false), null);
        assertThat(scheduled.getStatusCode()).isEqualTo(HttpStatus.OK);
        switchCapability(VIDEO, false);

        ResponseEntity<Map> fired = call(restTemplate, HttpMethod.POST, schedulePath(workflow.id()) + "/run-now",
                token, null, null);
        ResponseEntity<Map> history = call(restTemplate, HttpMethod.GET, schedulePath(workflow.id()) + "/runs", token,
                null, VIETNAMESE);

        assertThat(fired.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(fired.getBody()).containsEntry("code", SWITCHED_OFF);
        Map<String, Object> newest = (Map<String, Object>) ((List<?>) history.getBody().get("items")).getFirst();
        assertThat(newest).containsEntry("status", "failed").containsEntry("errorCode", SWITCHED_OFF);
        assertThat(newest.get("errorMessage").toString()).contains("năng lực " + VIDEO);
        assertThat(runCount(workflow.id())).isZero();
    }

    @Test
    void switchingTheCapabilityBackOnLetsTheSameStartThrough() {
        WorkflowView workflow = videoWorkflow();
        switchCapability(VIDEO, false);
        assertThat(start(workflow.id(), null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);

        switchCapability(VIDEO, true);
        ResponseEntity<Map> started = start(workflow.id(), null);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runCount(workflow.id())).isOne();
        // The started run holds a provider job; stop it so nothing is left running after the test.
        ResponseEntity<Map> cancelled = call(restTemplate, HttpMethod.POST,
                "/api/v1/runs/" + started.getBody().get("id") + "/cancel", token, null, null);
        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void renamingAnotherStepOfAWorkflowHoldingTheSwitchedOffStepIsRefusedAndChangesNothing() {
        WorkflowView workflow = videoWorkflow();
        switchCapability(VIDEO, false);
        UUID firstStep = workflow.steps().getFirst().id();

        ResponseEntity<Map> renamed = call(restTemplate, HttpMethod.PATCH,
                "/api/v1/workflows/" + workflow.id() + "/steps/" + firstStep, token, Map.of("name", "renamed"), null);

        assertThat(renamed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) renamed.getBody().get("errors")).containsOnlyKeys("steps[1].type");
        assertThat(jdbc.queryForObject("SELECT name FROM workflow_step WHERE id = ?", String.class, firstStep))
                .isEqualTo("say");
    }

    /** {@code echo}, {@code generate_video}, {@code echo}: the video step is the second. */
    private WorkflowView videoWorkflow() {
        return newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", VIDEO, null), new NewWorkflowStep("done", "echo", null));
    }

    /** Writes the switch through the admin route, then waits for the reload that write triggers. */
    private void switchCapability(String capability, boolean on) {
        ResponseEntity<Map> response = call(restTemplate, HttpMethod.PUT, CAPABILITIES + "/" + capability + "/enabled",
                token, Map.of("enabled", on), null);
        assertThat(response.getStatusCode()).as("switch " + capability).isEqualTo(HttpStatus.OK);
        CapabilityState expected = on ? CapabilityState.ON : CapabilityState.OFF;
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(catalog.capabilityState(capability))
                .isEqualTo(expected));
    }

    private ResponseEntity<Map> start(UUID workflowId, String language) {
        return call(restTemplate, HttpMethod.POST, "/api/v1/workflows/" + workflowId + "/runs", token,
                new StartRunRequestView("hello"), language);
    }

    private ResponseEntity<Map> appendStep(UUID workflowId, String type, String language) {
        return call(restTemplate, HttpMethod.POST, "/api/v1/workflows/" + workflowId + "/steps", token,
                Map.of("type", type, "name", "clip"), language);
    }

    private String pendingReviewTask(UUID runId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<List> tasks = restTemplate.exchange("/api/v1/runs/" + runId + "/review-tasks", HttpMethod.GET,
                new HttpEntity<>(null, headers), List.class);
        assertThat(tasks.getBody()).hasSize(1);
        return ((Map<String, Object>) tasks.getBody().getFirst()).get("id").toString();
    }

    private long runCount(UUID workflowId) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class, workflowId);
    }

    private UUID insertRun(WorkflowView workflow, String status) {
        UUID runId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, error_message, "
                + "started_at, finished_at) VALUES (?, ?, ?, ?, 'in', 'failed', ?, ?)", runId, workflow.id(),
                owner.id(), status, now, now);
        return runId;
    }

    private UUID insertStep(UUID runId, int order, String type, String status, String errorCode) {
        UUID stepId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        boolean completed = "completed".equals(status);
        jdbc.update("INSERT INTO run_step (id, run_id, step_order, type, status, input, output, error_code, "
                + "error_message, started_at, finished_at) VALUES (?, ?, ?, ?, ?, 'in', ?, ?, ?, ?, ?)",
                stepId, runId, order, type, status, completed ? "carried" : null, errorCode,
                errorCode == null ? null : "failed", now, now);
        return stepId;
    }
}

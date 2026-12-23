package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.api.WorkflowView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** A run that read an unmarked data-store entry, however far back, is never a workflow's public sample. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@SuppressWarnings({"unchecked", "rawtypes"})
class WorkflowDataStoreSampleIT extends AbstractWorkflowHttpIT {

    private static final String BACKFILL = "db/migration/V2026.12.23.206__run_step_reused_from_backfill.sql";
    private static final NewWorkflowStep READ = new NewWorkflowStep("read", "echo", "{data:notes}");
    private static final NewWorkflowStep SHOW = new NewWorkflowStep("show", "echo", null);

    @Autowired
    private JdbcTemplate jdbc;

    private UserView owner;
    private String token;
    private String viewer;

    @BeforeEach
    void anOwnerAndAViewer() {
        owner = newUser("ds-sample");
        token = loginAs(owner);
        viewer = loginAs(newUser("ds-sample-viewer"));
    }

    @Test
    void aRetryOfARunWhoseCalledWorkflowReadAnUnmarkedEntryIsNotPinnedNorIsARetryOfThatRetry() {
        WorkflowView called = newWorkflow(owner.id(), false, READ);
        WorkflowView shown = newWorkflow(owner.id(), true, call(called), SHOW);
        putEntry(called, "\"a private sentence\"");
        UUID first = completed(shown);

        UUID retried = retry(first, 2);
        UUID retriedAgain = retry(retried, 2);

        assertRefused(shown, first);
        assertRefused(shown, retried);
        assertRefused(shown, retriedAgain);

        mark(called, true);
        assertThat(pin(shown, retriedAgain).getStatusCode().value()).isEqualTo(200);
        assertThat(sample(shown, viewer)).containsEntry("text", "a private sentence");

        mark(called, false);
        assertThat(sample(shown, viewer)).isNull();
        assertRefused(shown, retriedAgain);
    }

    @Test
    void aReadTwoCallsDeepIsFoundThroughARetry() {
        WorkflowView deepest = newWorkflow(owner.id(), false, READ);
        WorkflowView middle = newWorkflow(owner.id(), false, call(deepest));
        WorkflowView shown = newWorkflow(owner.id(), true, call(middle), SHOW);
        putEntry(deepest, "\"a private sentence\"");

        assertRefused(shown, retry(completed(shown), 2));
    }

    @Test
    void aRunThatReadAnUnmarkedEntryIsRefusedWhateverItsResultSays() {
        WorkflowView shown = newWorkflow(owner.id(), true, READ, SHOW);
        putEntry(shown, "\"50%\"");
        UUID run = completed(shown);

        result(run, "Everything is 50% off until Sunday");
        assertRefused(shown, run);
        result(run, "Half price until Sunday");
        assertRefused(shown, run);
    }

    @Test
    void aRetryMadeBeforeCopiesNamedTheirOriginalIsLinkedByTheBackfill() throws IOException {
        WorkflowView called = newWorkflow(owner.id(), false, READ);
        WorkflowView shown = newWorkflow(owner.id(), true, call(called), SHOW);
        putEntry(called, "\"a private sentence\"");
        UUID retried = retry(completed(shown), 2);
        UUID retriedAgain = retry(retried, 2);
        jdbc.update("UPDATE run_step SET reused_from_step_id = NULL WHERE run_id IN (?, ?)", retried, retriedAgain);
        assertThat(preview(shown, retriedAgain).getStatusCode().value()).isEqualTo(200);
        String backfill = new ClassPathResource(BACKFILL).getContentAsString(StandardCharsets.UTF_8);

        jdbc.update(backfill);

        assertRefused(shown, retried);
        assertRefused(shown, retriedAgain);
        assertThat(jdbc.update(backfill)).isZero();
    }

    private static NewWorkflowStep call(WorkflowView workflow) {
        return new NewWorkflowStep("call", "workflow.call", null, "{\"workflowId\":\"" + workflow.id() + "\"}");
    }

    private UUID completed(WorkflowView workflow) {
        return completed(workflowRunService.startRun(owner.id(), workflow.id(), "in", null, null, null,
                RunOptions.DEFAULTS, true).id());
    }

    private UUID completed(UUID runId) {
        assertThat(awaitTerminal(owner.id(), runId).status()).isEqualTo("completed");
        return runId;
    }

    private UUID retry(UUID runId, int fromStep) {
        ResponseEntity<Map> response = post("/api/v1/runs/" + runId + "/retry", token,
                Map.of("fromStepOrder", fromStep, "acknowledgeCost", true), Map.class);
        assertThat(response.getStatusCode().value()).as("%s", response.getBody()).isEqualTo(200);
        return completed(UUID.fromString((String) response.getBody().get("id")));
    }

    private void result(UUID runId, String text) {
        jdbc.update("UPDATE run_step SET edited_output = ?, edited_at = now(), edit_diff_pct = 50 "
                + "WHERE run_id = ? AND step_order = 2", text, runId);
    }

    private void assertRefused(WorkflowView workflow, UUID runId) {
        ResponseEntity<Map> preview = preview(workflow, runId);
        assertThat(preview.getStatusCode().value()).as("%s", preview.getBody()).isEqualTo(422);
        assertThat((String) preview.getBody().get("detail")).contains("notes");
        assertThat(put(workflow, runId, "0".repeat(64)).getStatusCode().value()).isEqualTo(422);
    }

    private ResponseEntity<Map> preview(WorkflowView workflow, UUID runId) {
        return get("/api/v1/workflows/" + workflow.id() + "/sample/preview?runId=" + runId, token, Map.class);
    }

    private ResponseEntity<Map> pin(WorkflowView workflow, UUID runId) {
        return put(workflow, runId, preview(workflow, runId).getBody().get("contentHash"));
    }

    private ResponseEntity<Map> put(WorkflowView workflow, UUID runId, Object hash) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange("/api/v1/workflows/" + workflow.id() + "/sample", HttpMethod.PUT,
                new HttpEntity<>(Map.of("runId", runId, "contentHash", hash), headers), Map.class);
    }

    private Map<String, Object> sample(WorkflowView workflow, String bearer) {
        return (Map<String, Object>) get("/api/v1/workflows/" + workflow.id() + "/showcase", bearer, Map.class)
                .getBody().get("sample");
    }

    private void mark(WorkflowView workflow, boolean marked) {
        jdbc.update("UPDATE workflow_data_store SET readable_by_runners = ? WHERE workflow_id = ?", marked,
                workflow.id());
    }

    private void putEntry(WorkflowView workflow, String json) {
        jdbc.update("INSERT INTO workflow_data_store (id, workflow_id, key, data_type, value, size_bytes, created_at,"
                + " updated_at) VALUES (?, ?, 'notes', 'text', ?::jsonb, ?, now(), now())",
                UUID.randomUUID(), workflow.id(), json, json.length());
    }
}

package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** The {@code workflow} Trash type over HTTP, with the switch on, against a real Postgres. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "flowcortex.trash.enabled=true")
@AutoConfigureTestRestTemplate
@SuppressWarnings({"unchecked", "rawtypes"})
class WorkflowTrashIT extends AbstractWorkflowHttpIT {

    private static final String WORKFLOWS = "/api/v1/workflows/";
    private static final String TRASH = "/api/v1/trash";

    @Autowired
    private JdbcTemplate jdbc;

    private UserView owner;
    private String token;
    private UUID workflowId;
    private String name;

    @BeforeEach
    void aWorkflowOfAFreshMember() {
        owner = newUser("wf-trash");
        token = loginAs(owner);
        var workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        workflowId = workflow.id();
        name = workflow.name();
    }

    @Test
    void aDeletedWorkflowIsListedItsLinkAndSchedulesStopAndRestoreBringsItBackPrivate() {
        String key = (String) call(HttpMethod.PATCH, WORKFLOWS + workflowId + "/visibility", token,
                Map.of("visibility", "unlisted")).getBody().get("shareKey");
        UserView visitor = newUser("wf-trash-visitor");
        String visitorToken = loginAs(visitor);
        assertThat(call(HttpMethod.GET, WORKFLOWS + workflowId + "?key=" + key, visitorToken, null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        schedule(visitor.id());
        UUID runId = run(owner.id(), "completed");

        assertThat(call(HttpMethod.DELETE, WORKFLOWS + workflowId, token, null).getStatusCode().is2xxSuccessful())
                .isTrue();

        List<Map<String, Object>> listed =
                (List<Map<String, Object>>) call(HttpMethod.GET, TRASH + "?type=workflow", token, null).getBody()
                        .get("items");
        assertThat(listed).singleElement().satisfies(item -> assertThat(item).containsEntry("name", name)
                .containsEntry("id", workflowId.toString()).containsEntry("location", "Workflows"));
        assertThat(call(HttpMethod.GET, WORKFLOWS + "by-key/" + key, null, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForMap("SELECT status, pause_reason FROM workflow_schedule WHERE workflow_id = ?",
                workflowId)).containsEntry("status", "paused").containsEntry("pause_reason", "workflowUnavailable");
        assertRunReadable(runId);

        assertThat(act("restore", token)).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> restored = call(HttpMethod.GET, WORKFLOWS + workflowId, token, null);
        assertThat(restored.getBody()).containsEntry("visibility", "private");
        assertThat((List<?>) restored.getBody().get("steps")).hasSize(1);
        assertThat(call(HttpMethod.GET, WORKFLOWS + "by-key/" + key, null, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, WORKFLOWS + workflowId, visitorToken, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_schedule WHERE workflow_id = ?", String.class,
                workflowId)).isEqualTo("paused");
        assertThat(jdbc.queryForObject("SELECT to_visibility FROM workflow_visibility_audit WHERE workflow_id = ? "
                + "ORDER BY created_at DESC LIMIT 1", String.class, workflowId)).isEqualTo("private");
        assertThat(act("restore", token)).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void deletingForGoodRemovesTheDefinitionButKeepsTheRunHistory() {
        schedule(owner.id());
        jdbc.update("INSERT INTO workflow_bookmark (user_id, workflow_id, created_at) VALUES (?, ?, now())",
                owner.id(), workflowId);
        UUID runId = run(owner.id(), "completed");
        call(HttpMethod.DELETE, WORKFLOWS + workflowId, token, null);

        assertThat(act("purge", token)).isEqualTo(HttpStatus.OK);

        for (String table : List.of("workflow_step", "workflow_version", "workflow_schedule", "workflow_bookmark")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE workflow_id = ?", Long.class,
                    workflowId)).as(table).isZero();
        }
        assertRunReadable(runId);
        assertThat(act("restore", token)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, WORKFLOWS + workflowId, token, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void deletingANeverRunWorkflowForGoodRemovesItsRow() {
        call(HttpMethod.DELETE, WORKFLOWS + workflowId, token, null);

        assertThat(act("purge", token)).isEqualTo(HttpStatus.OK);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow WHERE id = ?", Long.class, workflowId)).isZero();
    }

    @Test
    void anUnfinishedRunBlocksDeletingForGoodAndTheItemStays() {
        run(owner.id(), "waiting_approval");
        call(HttpMethod.DELETE, WORKFLOWS + workflowId, token, null);

        assertThat(act("purge", token)).isEqualTo(HttpStatus.CONFLICT);
        assertThat(act("restore", token)).isEqualTo(HttpStatus.OK);
    }

    @Test
    void anotherMemberCanNeitherRestoreNorDeleteItForGood() {
        call(HttpMethod.DELETE, WORKFLOWS + workflowId, token, null);
        String other = loginAs(newUser("wf-trash-other"));

        assertThat(act("restore", other)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(act("purge", other)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(act("restore", null)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(act("restore", token)).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aWorkflowStaffDeletedIsNotInItsOwnersTrash() {
        String staff = loginAs(newUser("wf-trash-staff"));

        call(HttpMethod.DELETE, "/api/v1/admin/workflows/" + workflowId, staff, null);

        assertThat(jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM workflow WHERE id = ?", Boolean.class,
                workflowId)).isTrue();
        assertThat(act("restore", token)).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private void assertRunReadable(UUID runId) {
        assertThat(call(HttpMethod.GET, "/api/v1/runs/" + runId, token, null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> history =
                (List<Map<String, Object>>) call(HttpMethod.GET, "/api/v1/runs", token, null).getBody().get("items");
        assertThat(history).singleElement().satisfies(row -> assertThat(row).containsEntry("workflowName", name));
    }

    private HttpStatusCode act(String action, String bearer) {
        return call(HttpMethod.POST, TRASH + "/" + action, bearer,
                Map.of("items", List.of(Map.of("type", "workflow", "id", workflowId.toString())))).getStatusCode();
    }

    private UUID run(UUID ownerId, String status) {
        UUID runId = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at, finished_at) "
                + "VALUES (?, ?, ?, ?, 'seed', ?, ?)", runId, workflowId, ownerId, status, at,
                "completed".equals(status) ? at : null);
        return runId;
    }

    private void schedule(UUID ownerId) {
        jdbc.update("INSERT INTO workflow_schedule (id, owner_id, workflow_id, frequency, local_time, time_zone, "
                + "status, next_run_at, acknowledge_cost, created_at, updated_at) VALUES (?, ?, ?, 'daily', '08:00', "
                + "'Asia/Ho_Chi_Minh', 'active', now() + interval '1 day', false, now(), now())", UUID.randomUUID(),
                ownerId, workflowId);
    }

    private ResponseEntity<Map> call(HttpMethod method, String path, String bearer, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }
}

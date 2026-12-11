package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** {@code POST /api/v1/workflows/{id}/steps} with a {@code position}, against the real, fully-wired app. */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class WorkflowStepInsertIT extends AbstractWorkflowHttpIT {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void aMemberInsertsAtPositionTwoAndTheLaterStepsMoveUp() {
        UserView owner = newUser("http-insert-owner");
        UUID workflowId = insertWorkflow(owner.id());
        insertStep(workflowId, 1, "A");
        insertStep(workflowId, 2, "B");
        insertStep(workflowId, 3, "C");
        String token = loginAs(owner);

        ResponseEntity<WorkflowStepResponseView> created = restTemplate.exchange(stepsPath(workflowId),
                HttpMethod.POST, json(token, null, Map.of("type", "echo", "name", "X", "position", 2)),
                WorkflowStepResponseView.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().stepOrder()).isEqualTo(2);
        assertThat(namesInOrder(workflowId)).containsExactly("A", "X", "B", "C");
    }

    @Test
    void aPositionOutsideTheListAnswers400NamingPositionInEnglishAndVietnamese() {
        UserView owner = newUser("http-insert-refused");
        UUID workflowId = insertWorkflow(owner.id());
        insertStep(workflowId, 1, "A");
        String token = loginAs(owner);

        for (int position : new int[] {0, 3}) {
            ResponseEntity<Map> english = restTemplate.exchange(stepsPath(workflowId), HttpMethod.POST,
                    json(token, null, Map.of("type", "echo", "position", position)), Map.class);
            ResponseEntity<Map> vietnamese = restTemplate.exchange(stepsPath(workflowId), HttpMethod.POST,
                    json(token, "vi", Map.of("type", "echo", "position", position)), Map.class);

            assertThat(english.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(errorsOf(english)).containsKey("position");
            assertThat(errorsOf(english).get("position")).startsWith("The position must be");
            assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(errorsOf(vietnamese).get("position")).startsWith("Vị trí phải");
        }
        assertThat(namesInOrder(workflowId)).containsExactly("A");
    }

    @Test
    void insertingBeforeAMediaFirstStepAnswers400NamingStepsOneTypeAndLeavesTheListAsItWas() {
        UserView owner = newUser("http-insert-media");
        UUID workflowId = insertWorkflow(owner.id());
        insertStep(workflowId, 1, "first", "probe");
        insertStep(workflowId, 2, "second", "probe");
        String token = loginAs(owner);

        ResponseEntity<Map> refused = restTemplate.exchange(stepsPath(workflowId), HttpMethod.POST,
                json(token, null, Map.of("type", "echo", "position", 1)), Map.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorsOf(refused)).containsKey("steps[1].type");
        assertThat(namesInOrder(workflowId)).containsExactly("first", "second");
    }

    @Test
    void aFractionalOrStringPositionAnswers400NamingPositionAndSavesNothing() {
        UserView owner = newUser("http-insert-fraction");
        UUID workflowId = insertWorkflow(owner.id());
        insertStep(workflowId, 1, "A");
        String token = loginAs(owner);

        for (Object position : new Object[] {1.5, "1"}) {
            ResponseEntity<Map> refused = restTemplate.exchange(stepsPath(workflowId), HttpMethod.POST,
                    json(token, null, Map.of("type", "echo", "position", position)), Map.class);

            assertThat(refused.getStatusCode()).as(String.valueOf(position)).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(errorsOf(refused)).containsKey("position");
        }
        assertThat(namesInOrder(workflowId)).containsExactly("A");
    }

    @Test
    void eightConcurrentInsertsAtPositionOneLeaveOrdersOneToEightWithNoGap() throws Exception {
        UserView owner = newUser("http-insert-race");
        UUID workflowId = insertWorkflow(owner.id());
        String token = loginAs(owner);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<HttpStatus>> inserts = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                inserts.add(() -> HttpStatus.valueOf(restTemplate.exchange(stepsPath(workflowId), HttpMethod.POST,
                        json(token, null, Map.of("type", "echo", "position", 1)), String.class)
                        .getStatusCode().value()));
            }
            // The first insert meets an empty list, where only position 1 is valid, so every request is a 201.
            for (Future<HttpStatus> result : pool.invokeAll(inserts)) {
                assertThat(result.get()).isEqualTo(HttpStatus.CREATED);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbcTemplate.queryForList("SELECT step_order FROM workflow_step WHERE workflow_id = ? "
                + "ORDER BY step_order", Integer.class, workflowId)).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> errorsOf(ResponseEntity<Map> response) {
        return (Map<String, String>) response.getBody().get("errors");
    }

    private static String stepsPath(UUID workflowId) {
        return "/api/v1/workflows/" + workflowId + "/steps";
    }

    private static HttpEntity<Object> json(String token, String language, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (language != null) {
            headers.set(HttpHeaders.ACCEPT_LANGUAGE, language);
        }
        return new HttpEntity<>(body, headers);
    }

    private List<String> namesInOrder(UUID workflowId) {
        return jdbcTemplate.queryForList("SELECT name FROM workflow_step WHERE workflow_id = ? ORDER BY step_order",
                String.class, workflowId);
    }

    private void insertStep(UUID workflowId, int order, String name) {
        insertStep(workflowId, order, name, "echo");
    }

    private void insertStep(UUID workflowId, int order, String name, String type) {
        jdbcTemplate.update("INSERT INTO workflow_step (id, workflow_id, step_order, name, type) "
                + "VALUES (?, ?, ?, ?, ?)", UUID.randomUUID(), workflowId, order, name, type);
    }

    private UUID insertWorkflow(UUID ownerId) {
        UUID id = UUID.randomUUID();
        java.sql.Timestamp now = java.sql.Timestamp.from(java.time.Instant.now());
        jdbcTemplate.update("INSERT INTO workflow (id, owner_id, name, is_shared, visibility, created_at, updated_at, "
                + "status) VALUES (?, ?, 'Seeded', false, 'private', ?, ?, 'draft')", id, ownerId, now, now);
        return id;
    }
}

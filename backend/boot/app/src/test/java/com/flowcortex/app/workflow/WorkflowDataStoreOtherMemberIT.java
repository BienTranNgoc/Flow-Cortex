package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Every way a member can start another member's workflow without pressing Run on it is refused an unmarked data-store
 * entry, and no answer they get holds its value. Chat has its own test beside the chat ones.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.workflow.batch.dispatch-enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
@DirtiesContext
class WorkflowDataStoreOtherMemberIT extends AbstractWorkflowHttpIT {

    private static final String SECRET = "token-7391-private";
    private static final String REFUSED = "data_store_key_not_found";
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkflowScheduleRepository schedules;

    @Autowired
    private List<ClusterJob> clusterJobs;

    private UserView ben;
    private String token;
    private WorkflowView anas;

    @BeforeEach
    void aSharedWorkflowReadingItsOwnersUnmarkedEntry() {
        UserView ana = newUser("ds-other-ana");
        ben = newUser("ds-other-ben");
        token = loginAs(ben);
        anas = newWorkflow(ana.id(), true, new NewWorkflowStep("read", "echo", "{data:notes}"));
        jdbc.update("INSERT INTO workflow_data_store (id, workflow_id, key, data_type, value, size_bytes, created_at,"
                + " updated_at) VALUES (?, ?, 'notes', 'text', ?::jsonb, 20, now(), now())",
                UUID.randomUUID(), anas.id(), "\"" + SECRET + "\"");
    }

    @Test
    void throughAWorkflowThatCallsIt() {
        WorkflowView bens = newWorkflow(ben.id(), false, new NewWorkflowStep("call", "workflow.call", null,
                "{\"workflowId\":\"" + anas.id() + "\"}"));

        UUID run = workflowRunService.startRun(ben.id(), bens.id(), "x").id();

        assertThat(awaitTerminal(ben.id(), run).steps().getFirst().errorCode())
                .isEqualTo("workflow_call_child_failed");
        assertAnswersHoldNoSecret("/api/v1/runs/" + run);
        assertRefused(bensRunOfAnas());
    }

    @Test
    void throughABatch() {
        ResponseEntity<Map> created = post("/api/v1/workflows/" + anas.id() + "/batches", token,
                Map.of("rows", List.of("x"), "concurrency", 1), Map.class);
        assertThat(created.getStatusCode().value()).as("%s", created.getBody()).isEqualTo(201);
        String batch = "/api/v1/batches/" + created.getBody().get("id");

        await().atMost(WAIT).until(() -> {
            job("workflow.batch-dispatch").run();
            return "completed_with_errors".equals(get(batch, token, Map.class).getBody().get("status"));
        });

        assertAnswersHoldNoSecret(batch, batch + "/rows");
        assertRefused(bensRunOfAnas());
    }

    @Test
    void throughASchedule() {
        Instant now = Instant.now();
        schedules.upsert(UUID.randomUUID(), ben.id(), anas.id(), "daily", null, null, LocalTime.of(8, 0),
                "Asia/Ho_Chi_Minh", true, now.minus(Duration.ofHours(1)), "x", false, now);

        job("workflow.schedule-tick").run();

        assertRefused(bensRunOfAnas());
        assertAnswersHoldNoSecret("/api/v1/workflows/" + anas.id() + "/schedule",
                "/api/v1/workflows/" + anas.id() + "/schedule/runs");
    }

    private UUID bensRunOfAnas() {
        return jdbc.queryForObject("SELECT id FROM workflow_run WHERE owner_id = ? AND workflow_id = ?", UUID.class,
                ben.id(), anas.id());
    }

    private void assertRefused(UUID run) {
        assertThat(awaitTerminal(ben.id(), run).status()).isEqualTo("error");
        assertThat(workflowRunService.getRun(ben.id(), run).steps().getFirst().errorCode()).isEqualTo(REFUSED);
        assertAnswersHoldNoSecret("/api/v1/runs/" + run, "/api/v1/notifications");
    }

    private void assertAnswersHoldNoSecret(String... paths) {
        for (String path : paths) {
            ResponseEntity<String> answer = get(path, token, String.class);
            assertThat(answer.getStatusCode().value()).as(path).isEqualTo(200);
            assertThat(answer.getBody()).as(path).isNotBlank().doesNotContain(SECRET);
        }
    }

    private ClusterJob job(String name) {
        return clusterJobs.stream().filter(job -> name.equals(job.name())).findFirst()
                .orElseThrow(() -> new AssertionError(name + " is not registered"));
    }
}

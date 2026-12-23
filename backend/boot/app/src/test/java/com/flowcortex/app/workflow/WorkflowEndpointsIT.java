package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * {@code /api/v1/workflows}, {@code /api/v1/workflows/{id}/runs}, {@code
 * /api/v1/runs/{id}} against the real, fully-wired app. Covers the
 * HTTP-level start-returns-200-before-steps-finish behavior, shared-demo
 * visibility, and the 404 shapes for an unknown/foreign workflow or run.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class WorkflowEndpointsIT extends AbstractWorkflowHttpIT {

    private static final UUID DUB_WORKFLOW = UUID.fromString("6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001");
    private static final UUID ECHO_DEMO = UUID.fromString("f2c8d6ef-9d9c-4c8a-91b3-7c6a7d2fb101");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void aMemberSeesTheSeededDubWorkflowWithItsEightStepsInOrderAndTheirConfigs() {
        String memberToken = loginAs(newMember("http-dub-seed"));

        ResponseEntity<WorkflowResponseView[]> list =
                get("/api/v1/workflows", memberToken, WorkflowResponseView[].class);
        ResponseEntity<WorkflowResponseView> detail =
                get("/api/v1/workflows/" + DUB_WORKFLOW, memberToken, WorkflowResponseView.class);

        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody()).filteredOn(workflow -> DUB_WORKFLOW.equals(workflow.id()))
                .singleElement().satisfies(workflow -> {
                    assertThat(workflow.name()).isEqualTo("Lồng tiếng Việt");
                    assertThat(workflow.isShared()).isTrue();
                });
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detail.getBody().steps()).extracting(WorkflowStepResponseView::type).containsExactly(
                "probe", "extract_audio", "transcribe", "translate", "APPROVAL_CHECKPOINT", "separate_audio", "tts",
                "compose_dub");
        assertThat(detail.getBody().steps()).extracting(WorkflowStepResponseView::mode).containsExactly(
                "remote", "remote", "remote", "inline", "inline", "remote", "inline", "remote");
        assertThat(dubStepConfigIs(1, "{\"maxDurationMs\":60049,\"requireAudio\":true}")).isTrue();
        assertThat(dubStepConfigIs(3, "{\"language\":\"zh\",\"outputInputs\":[{\"stepOrder\":2,"
                + "\"outputName\":\"source-audio.wav\",\"inputKey\":\"audio\"}]}")).isTrue();
        assertThat(dubStepConfigIs(8, "{\"label\":\"Lồng tiếng AI\",\"outputInputs\":["
                + "{\"stepOrder\":6,\"outputName\":\"accompaniment.wav\",\"inputKey\":\"music\"},"
                + "{\"stepOrder\":7,\"outputName\":\"voice.wav\",\"inputKey\":\"voice\",\"optional\":true},"
                + "{\"stepOrder\":7,\"outputName\":\"voice-manifest.json\",\"inputKey\":\"manifest\"}]}")).isTrue();
        for (int order : new int[] {2, 4, 5, 6, 7}) {
            assertThat(dubStepConfigIs(order, "{}")).as("config of step %d", order).isTrue();
        }
        assertThat(jdbcTemplate.queryForList("SELECT input_ref FROM workflow_step WHERE workflow_id = ? "
                + "ORDER BY step_order", String.class, DUB_WORKFLOW))
                .containsExactly(null, null, null, null, null, null, "{step:5.segments}", null);
    }

    @Test
    void aMembersListHasNoEchoDemoWhileItsOwnerStillReadsAnExistingRunOfIt() {
        UserView member = newMember("http-echo-demo-hidden");
        String memberToken = loginAs(member);
        UUID runId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at, "
                + "finished_at) VALUES (?, ?, ?, 'completed', 'https://v.douyin.com/demo', ?, ?)", runId,
                ECHO_DEMO, member.id(), now, now);
        jdbcTemplate.update("INSERT INTO run_step (id, run_id, step_order, type, status, output, started_at, "
                + "finished_at) VALUES (?, ?, 1, 'echo', 'completed', 'https://v.douyin.com/demo', ?, ?)",
                UUID.randomUUID(), runId, now, now);

        ResponseEntity<WorkflowResponseView[]> list =
                get("/api/v1/workflows", memberToken, WorkflowResponseView[].class);
        ResponseEntity<RunResponseView> run = get("/api/v1/runs/" + runId, memberToken, RunResponseView.class);

        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody()).extracting(WorkflowResponseView::name).doesNotContain("Douyin Video Repurpose");
        assertThat(list.getBody()).extracting(WorkflowResponseView::id).doesNotContain(ECHO_DEMO);
        assertThat(run.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(run.getBody().id()).isEqualTo(runId);
        assertThat(run.getBody().workflowId()).isEqualTo(ECHO_DEMO);
    }

    @Test
    void listIncludesSharedWorkflowsFromOtherOwners() {
        UserView owner = newUser("http-shared-owner");
        UserView viewer = newUser("http-shared-viewer");
        WorkflowView shared = newWorkflow(owner.id(), true, new NewWorkflowStep("only", "echo", null));
        String viewerToken = loginAs(viewer);

        ResponseEntity<WorkflowResponseView[]> response =
                get("/api/v1/workflows", viewerToken, WorkflowResponseView[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).extracting(WorkflowResponseView::id).contains(shared.id());
    }

    @Test
    void getWorkflowIncludesItsStepsInOrder() {
        UserView owner = newUser("http-detail-owner");
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("second", "echo", null));
        String token = loginAs(owner);

        ResponseEntity<WorkflowResponseView> response =
                get("/api/v1/workflows/" + workflow.id(), token, WorkflowResponseView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().steps()).extracting(WorkflowStepResponseView::stepOrder).containsExactly(1, 2);
    }

    @Test
    void eachWorkflowStepAndRunStepSaysWhetherItRunsInlineOrRemote() {
        UserView owner = newUser("http-step-mode");
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("check", "probe", null),
                new NewWorkflowStep("echo", "echo", null));
        String token = loginAs(owner);
        UUID runId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at) "
                + "VALUES (?, ?, ?, 'running', 'clip.mp4', ?)", runId, workflow.id(), owner.id(), now);
        jdbcTemplate.update("INSERT INTO run_step (id, run_id, step_order, type, status) VALUES "
                + "(?, ?, 1, 'probe', 'pending'), (?, ?, 2, 'echo', 'pending')",
                UUID.randomUUID(), runId, UUID.randomUUID(), runId);

        ResponseEntity<WorkflowResponseView> workflowResponse =
                get("/api/v1/workflows/" + workflow.id(), token, WorkflowResponseView.class);
        ResponseEntity<RunResponseView> runResponse = get("/api/v1/runs/" + runId, token, RunResponseView.class);

        assertThat(workflowResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(workflowResponse.getBody().steps()).extracting(WorkflowStepResponseView::mode)
                .containsExactly("remote", "inline");
        assertThat(runResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runResponse.getBody().steps()).extracting(RunStepResponseView::mode)
                .containsExactly("remote", "inline");
    }

    @Test
    void getUnknownWorkflowReturns404ProblemDetail() {
        UserView user = newUser("http-unknown-workflow");
        String token = loginAs(user);

        ResponseEntity<String> response = get("/api/v1/workflows/" + UUID.randomUUID(), token, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));
    }

    @Test
    void startRunReturns200ImmediatelyThenPollingShowsCompletion() {
        UserView user = newUser("http-start-run");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(user);

        ResponseEntity<RunResponseView> startResponse =
                post("/api/v1/workflows/" + workflow.id() + "/runs", token, new StartRunRequestView("hello"),
                        RunResponseView.class);

        assertThat(startResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunResponseView started = startResponse.getBody();
        assertThat(started.status()).isEqualTo("running");
        assertThat(started.steps()).allSatisfy(step -> assertThat(step.status()).isEqualTo("pending"));

        RunResponseView finished = awaitTerminalHttp(token, started.id(), Duration.ofSeconds(10));
        assertThat(finished.status()).isEqualTo("completed");
        assertThat(finished.steps().get(0).output()).isEqualTo("hello");
    }

    @Test
    void getRunIsOwnerScopedForeignRunReturns404() {
        UserView owner = newUser("http-run-owner");
        UserView otherUser = newUser("http-run-other");
        WorkflowView shared = newWorkflow(owner.id(), true, new NewWorkflowStep("only", "echo", null));
        String ownerToken = loginAs(owner);
        String otherToken = loginAs(otherUser);

        ResponseEntity<RunResponseView> startResponse =
                post("/api/v1/workflows/" + shared.id() + "/runs", ownerToken, new StartRunRequestView("hi"),
                        RunResponseView.class);
        UUID runId = startResponse.getBody().id();

        ResponseEntity<String> foreignRead = get("/api/v1/runs/" + runId, otherToken, String.class);
        assertThat(foreignRead.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreignRead.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));

        ResponseEntity<RunResponseView> ownRead = get("/api/v1/runs/" + runId, ownerToken, RunResponseView.class);
        assertThat(ownRead.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void unauthenticatedRequestsAreRejected() {
        ResponseEntity<String> response = get("/api/v1/workflows", null, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));
    }

    @Test
    void suspendedUserWithStillValidTokenReturns403OnWorkflowCall() {
        // A self-owned ADMIN (newUser) can no longer suspend itself (the
        // self-lockout guard, UserServiceImpl#updateUser), so this suspends
        // a MEMBER managed by an owning admin instead — workflow access is
        // open to MEMBER too, so this still proves the same live-suspend
        // property on `/api/v1/workflows`.
        UserView owner = newUser("http-live-suspend-workflow-owner");
        UserView user = userService.createUser(owner.id(), uniqueEmail("http-live-suspend-workflow"),
                "password123", "Soon Suspended", "MEMBER");
        String token = loginAs(user);

        userService.updateUser(owner.id(), user.id(), null, null, null, "SUSPENDED");

        ResponseEntity<String> response = get("/api/v1/workflows", token, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));
    }

    @Test
    void startRunOversizedInputReturns400NamingTheField() {
        UserView user = newUser("http-oversized-input");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(user);
        String oversizedInput = "x".repeat(10_001);

        ResponseEntity<String> response = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRunRequestView(oversizedInput), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));
        assertThat(response.getBody()).contains("\"input\"");
    }

    @Test
    void startRunWithAVoiceOtherThanFemaleOrMaleReturns400NamingOptionsVoiceAndCreatesNoRun() {
        UserView user = newUser("http-robot-voice");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(user);

        ResponseEntity<String> response = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", "hello", "options", Map.of("voice", "robot")), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("application/problem+json"));
        assertThat(response.getBody()).contains("\"errors\":{\"options.voice\":");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflow.id())).isZero();
    }

    @Test
    void aRunKeepsTheChosenVoiceAndFemaleWhenNoneIsChosen() {
        UserView user = newUser("http-run-voice");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(user);

        RunResponseView unchosen = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRunRequestView("hello"), RunResponseView.class).getBody();
        RunResponseView male = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", "hello", "options", Map.of("voice", "male")), RunResponseView.class).getBody();

        assertThat(jdbcTemplate.queryForObject("SELECT options->>'voice' FROM workflow_run WHERE id = ?",
                String.class, unchosen.id())).isEqualTo("female");
        assertThat(jdbcTemplate.queryForObject("SELECT options->>'voice' FROM workflow_run WHERE id = ?",
                String.class, male.id())).isEqualTo("male");
    }

    @Test
    void aRunKeepsItsSalesFactsAndNoneWhenAllAreBlank() {
        UserView user = newUser("http-run-sales");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(user);

        RunResponseView selling = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", "hello", "options", Map.of("sales",
                        Map.of("product", " Quạt mini ", "price", 199_000, "offer", " "))),
                RunResponseView.class).getBody();
        RunResponseView blank = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", "hello", "options", Map.of("voice", "male", "sales", Map.of("product", " "))),
                RunResponseView.class).getBody();

        assertThat(jdbcTemplate.queryForObject("SELECT options = '{\"voice\":\"female\",\"sales\":"
                + "{\"product\":\"Quạt mini\",\"price\":199000}}'::jsonb FROM workflow_run WHERE id = ?",
                Boolean.class, selling.id())).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT options = '{\"voice\":\"male\"}'::jsonb FROM workflow_run "
                + "WHERE id = ?", Boolean.class, blank.id())).isTrue();
    }

    @Test
    void salesFactsOutOfBoundsReturn400NamingTheFieldAndCreateNoRun() {
        UserView user = newUser("http-bad-sales");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "echo", null));
        String token = loginAs(user);
        Map<String, Map<String, Object>> refused = Map.of(
                "options.sales.price", Map.of("price", 999),
                "options.sales.product", Map.of("product", "a".repeat(81)));

        refused.forEach((field, sales) -> {
            ResponseEntity<String> response = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                    Map.of("input", "hello", "options", Map.of("sales", sales)), String.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).contains("\"errors\":{\"" + field + "\":");
        });
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflow.id())).isZero();
    }

    @Test
    void aRunShowsTheFileNamePickupAndOutputNamesButNeverWhereTheObjectIsStored() {
        UserView user = newUser("http-step-outputs");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("only", "probe", null));
        String token = loginAs(user);
        UUID runId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        String upload = "{\"key\":\"source\",\"bucket\":\"flowcortex-uploads\",\"objectKey\":\"owner/upload\"}";
        jdbcTemplate.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at, "
                + "finished_at) VALUES (?, ?, ?, 'completed', ?, ?, ?)", runId, workflow.id(), user.id(), "clip.mp4",
                now, now);
        jdbcTemplate.update("INSERT INTO run_step (id, run_id, step_order, type, status, input, output, outputs, "
                        + "started_at, picked_up_at, delivery_count, progress_percent, finished_at) "
                        + "VALUES (?, ?, 1, 'probe', 'completed', ?, '{}', ?::jsonb, ?, ?, 1, 100, ?)",
                UUID.randomUUID(), runId, upload, "[{\"name\":\"video-details.json\",\"bucket\":\"flowcortex-media\","
                        + "\"objectKey\":\"runs/" + runId + "/steps/1/video-details.json\","
                        + "\"mime\":\"application/json\",\"bytes\":42}]", now, now, now);

        ResponseEntity<String> response = get("/api/v1/runs/" + runId, token, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .contains("\"input\":\"clip.mp4\"")
                .contains("\"pickedUpAt\"", "\"deliveryCount\":1", "\"progressPercent\":100", "\"attempt\":1")
                .contains("\"outputs\":[{\"name\":\"video-details.json\",\"mime\":\"application/json\",\"bytes\":42}]")
                .doesNotContain("objectKey", "flowcortex-media", "flowcortex-uploads", "owner/upload", "bucket");
    }

    /** A MEMBER, the role the shared workflows are listed for; {@code newUser} makes an admin. */
    private UserView newMember(String prefix) {
        UserView admin = newUser(prefix + "-admin");
        return userService.createUser(admin.id(), uniqueEmail(prefix), "password123", prefix, "MEMBER");
    }

    private boolean dubStepConfigIs(int order, String config) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("SELECT config = ?::jsonb FROM workflow_step "
                + "WHERE workflow_id = ? AND step_order = ?", Boolean.class, config, DUB_WORKFLOW, order));
    }

    private RunResponseView awaitTerminalHttp(String token, UUID runId, Duration timeout) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        RunResponseView last = get("/api/v1/runs/" + runId, token, RunResponseView.class).getBody();
        while ("running".equals(last.status()) && System.currentTimeMillis() < deadline) {
            sleep();
            last = get("/api/v1/runs/" + runId, token, RunResponseView.class).getBody();
        }
        if ("running".equals(last.status())) {
            throw new AssertionError("Timed out waiting for run " + runId + " to finish — last: " + last);
        }
        return last;
    }

    private static void sleep() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

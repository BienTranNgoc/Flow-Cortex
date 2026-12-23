package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.application.provider.GeminiClient;
import com.flowcortex.workflow.application.provider.GeminiException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.BDDMockito;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The simulation over HTTP on a run that waits at its review, with the AI service replaced. The context is closed
 * afterwards: with dubbing on, its reaper would move runs other test classes seed.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
    "flowcortex.dub.enabled=true",
    "flowcortex.dub.gemini.api-key=fake-key-3c9e"})
@AutoConfigureTestRestTemplate
@DirtiesContext
class VirtualAudienceIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String REASON = "Một câu mở đầu chưa nói clip về gì";
    private static final List<Map<String, Object>> LINES =
            List.of(line(1, "Cả nhà ơi, xem này"), line(2, ""), line(3, "Nấu rất nhanh"));

    @MockitoBean
    private GeminiClient gemini;

    record ViewerView(String viewer, Integer leavesAt, String reason) {
    }

    record AudienceView(List<ViewerView> viewers) {
    }

    record ProblemView(String detail, String code) {
    }

    record TaskView(UUID id) {
    }

    record Waiting(UserView owner, String token, UUID runId, UUID taskId) {

        private String path() {
            return "/api/v1/review-tasks/" + taskId + "/audience-simulations";
        }
    }

    private static Map<String, Object> line(int index, String vi) {
        return Map.of("index", index, "vi", vi);
    }

    private static String threeSegments() {
        return IntStream.rangeClosed(1, 3).mapToObj(index -> "{\"index\":" + index + ",\"startMs\":"
                        + (index - 1) * 1000 + ",\"endMs\":" + index * 1000 + ",\"zh\":\"家人们\",\"vi\":\"Bản nháp\"}")
                .collect(Collectors.joining(",", "{\"segments\":[", "]}"));
    }

    private static String viewer(String viewer, Integer leavesAt, String reason) {
        return "{\"viewer\":\"" + viewer + "\",\"stays\":" + (leavesAt == null) + ",\"index\":" + leavesAt
                + ",\"reason\":\"" + reason + "\"}";
    }

    private Waiting waitingRun(String prefix, String input) {
        UserView owner = newUser(prefix);
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("draft", "echo", null),
                new NewWorkflowStep("review", "APPROVAL_CHECKPOINT", null),
                new NewWorkflowStep("rest", "echo", null));
        ResponseEntity<RunResponseView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRunRequestView(input), RunResponseView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        pollUntil(owner.id(), runId, run -> "waiting_approval".equals(run.status()), TIMEOUT);
        UUID taskId = get("/api/v1/runs/" + runId + "/review-tasks", token, TaskView[].class).getBody()[0].id();
        return new Waiting(owner, token, runId, taskId);
    }

    private String tasks(Waiting run) {
        return get("/api/v1/runs/" + run.runId() + "/review-tasks", run.token(), String.class).getBody();
    }

    private void assertRefused(Waiting run, String token, Object lines, HttpStatus status, String code) {
        ResponseEntity<ProblemView> refused = post(run.path(), token, Map.of("lines", lines), ProblemView.class);
        assertThat(refused.getStatusCode()).isEqualTo(status);
        assertThat(refused.getBody().code()).isEqualTo(code);
    }

    @Test
    void fiveViewersAreAnsweredWithoutATransactionAndTheReviewStaysAsItWas() {
        Waiting run = waitingRun("audience-ok", threeSegments());
        String tasksBefore = tasks(run);
        RunView runBefore = workflowRunService.getRun(run.owner().id(), run.runId());
        AtomicBoolean inTransaction = new AtomicBoolean();
        when(gemini.generateJsonOnce(eq("audience"), anyString(), anyString())).thenAnswer(call -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return "[" + String.join(",", viewer("half_listener", null, REASON),
                    viewer("ad_skipper", 3, "nên giảm còn 99 nghìn"), viewer("detail_seeker", 3, REASON),
                    viewer("story_follower", null, REASON), viewer("fast_scroller", 1, REASON)) + "]";
        });

        ResponseEntity<String> raw = post(run.path(), run.token(), Map.of("lines", LINES), String.class);
        ResponseEntity<AudienceView> response =
                post(run.path(), run.token(), Map.of("lines", LINES), AudienceView.class);

        assertThat(raw.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(raw.getBody()).contains("\"leavesAt\":null").contains("\"reason\":null").doesNotContain("99");
        assertThat(response.getBody().viewers()).containsExactly(
                new ViewerView("fast_scroller", 1, REASON),
                new ViewerView("story_follower", null, REASON),
                new ViewerView("detail_seeker", 3, REASON),
                new ViewerView("ad_skipper", 3, null),
                new ViewerView("half_listener", null, REASON));
        assertThat(inTransaction).isFalse();
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(gemini, times(2)).generateJsonOnce(eq("audience"), prompt.capture(), anyString());
        assertThat(prompt.getValue()).contains("Cả nhà ơi, xem này").contains("\"index\":3")
                .doesNotContain("\"index\":2").doesNotContain("Bản nháp").doesNotContain("家人们");
        assertThat(tasks(run)).isEqualTo(tasksBefore);
        assertThat(workflowRunService.getRun(run.owner().id(), run.runId())).isEqualTo(runBefore);
    }

    @Test
    void everyRefusalComesBeforeTheAiIsAsked() {
        Waiting run = waitingRun("audience-refused", threeSegments());
        String stranger = loginAs(newUser("audience-stranger"));
        Waiting unknown = new Waiting(run.owner(), run.token(), run.runId(), UUID.randomUUID());

        assertThat(post(run.path(), null, Map.of("lines", LINES), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertRefused(run, stranger, LINES, HttpStatus.NOT_FOUND, null);
        assertRefused(unknown, run.token(), LINES, HttpStatus.NOT_FOUND, null);

        List<Map<String, Object>> withNull = new ArrayList<>(LINES);
        withNull.set(1, null);
        List<Map<String, Object>> withoutText = new ArrayList<>(LINES);
        withoutText.set(1, Map.of("index", 2));
        for (Object lines : List.of(LINES.subList(0, 2), LINES.reversed(), withNull, withoutText)) {
            assertRefused(run, run.token(), lines, HttpStatus.BAD_REQUEST, null);
        }
        assertThat(post(run.path(), run.token(), Map.of(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertRefused(run, run.token(), List.of(line(1, ""), line(2, " "), line(3, "")),
                HttpStatus.UNPROCESSABLE_CONTENT, "NOTHING_TO_READ");
        assertRefused(run, run.token(), List.of(line(1, "a".repeat(20_000)), line(2, ""), line(3, "a")),
                HttpStatus.UNPROCESSABLE_CONTENT, "SCRIPT_TOO_LONG");

        Waiting script = waitingRun("audience-script", "a script");
        assertRefused(script, script.token(), LINES, HttpStatus.CONFLICT, null);

        assertThat(post("/api/v1/review-tasks/" + run.taskId() + "/approve", run.token(), null, String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertRefused(run, run.token(), LINES, HttpStatus.CONFLICT, null);

        verifyNoInteractions(gemini);
    }

    @Test
    void aFailingAiIsToldByItsCodeAndTheReviewCanStillBeApproved() {
        Waiting run = waitingRun("audience-failed", threeSegments());

        // One answer at a time: the test's HTTP client sends a request again after a 503.
        givenAnswer().willThrow(new GeminiException(GeminiException.Reason.QUOTA_EXCEEDED, "gemini-3.8-flash"));
        assertRefused(run, run.token(), LINES, HttpStatus.SERVICE_UNAVAILABLE, "provider_quota_exceeded");
        givenAnswer().willThrow(new GeminiException(GeminiException.Reason.UNAVAILABLE, "gemini-3.8-flash"));
        assertRefused(run, run.token(), LINES, HttpStatus.SERVICE_UNAVAILABLE, "provider_unavailable");
        givenAnswer().willReturn("[" + viewer("fast_scroller", 1, REASON) + "]");
        assertRefused(run, run.token(), LINES, HttpStatus.BAD_GATEWAY, "answer_unusable");

        assertThat(post("/api/v1/review-tasks/" + run.taskId() + "/approve", run.token(), null, String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private BDDMockito.BDDMyOngoingStubbing<String> givenAnswer() {
        reset(gemini);
        return BDDMockito.given(gemini.generateJsonOnce(anyString(), anyString(), anyString()));
    }
}

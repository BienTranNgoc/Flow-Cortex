package com.flowcortex.app.workflow;

import static com.flowcortex.app.workflow.FakeDubLlm.answered;
import static com.flowcortex.app.workflow.FakeDubLlm.failed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The wording memory around real runs, with the AI service replaced: an approval with an edit leads to one question
 * the run does not wait for, and a remembered pair reaches the next draft. The context is closed afterwards: with
 * dubbing on, its reaper would move runs other test classes seed.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "flowcortex.dub.enabled=true")
@AutoConfigureTestRestTemplate
@Import(FakeDubLlm.Config.class)
@DirtiesContext
class WordingSuggestionsIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String TRANSCRIPT =
            "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":3000,\"zh\":\"家人们看这个\"}]}";
    private static final String DRAFT = "Gia nhân, xem này";
    private static final String EDITED = "Cả nhà ơi, xem này";
    /** Only the question about edits carries this text. */
    private static final String ABOUT_EDITS = "A person corrected";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FakeDubLlm llm;

    record PairView(String zh, String vi, String current, boolean declined) {
    }

    record SuggestionsView(String status, List<PairView> pairs) {
    }

    record TaskView(UUID id, String originalPayload) {
    }

    record Reviewed(UserView owner, String token, UUID runId, TaskView task) {
    }

    @BeforeEach
    void resetTheAi() {
        llm.reset();
        givenAnswerAboutEdits(() -> failed(LlmJsonResult.Kind.UPSTREAM));
    }

    /** Every draft is {@link #DRAFT}; the question about edits gets {@code answer}. */
    private void givenAnswerAboutEdits(Supplier<LlmJsonResult> answer) {
        llm.answer = request -> request.userText().contains(ABOUT_EDITS) ? answer.get()
                : answered("[{\"index\":1,\"vi\":\"" + DRAFT + "\"}]");
    }

    private long asked(String text) {
        return llm.requests.stream().filter(request -> request.userText().contains(text)).count();
    }

    private Reviewed waitingRun(UserView owner, String token) {
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("transcript", "echo", null),
                new NewWorkflowStep("translate", "translate", null),
                new NewWorkflowStep("review", "APPROVAL_CHECKPOINT", null),
                new NewWorkflowStep("rest", "echo", null));
        ResponseEntity<RunResponseView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRunRequestView(TRANSCRIPT), RunResponseView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        awaitStatus(owner, runId, "waiting_approval");
        TaskView task = get("/api/v1/runs/" + runId + "/review-tasks", token, TaskView[].class).getBody()[0];
        return new Reviewed(owner, token, runId, task);
    }

    private Reviewed waitingRun(String prefix) {
        UserView owner = newUser(prefix);
        return waitingRun(owner, loginAs(owner));
    }

    private RunView awaitStatus(UserView owner, UUID runId, String status) {
        return pollUntil(owner.id(), runId, run -> status.equals(run.status()), TIMEOUT);
    }

    private RunView approve(Reviewed run, String line) {
        String reviewed = "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":3000,\"zh\":\"家人们看这个\",\"vi\":\""
                + line + "\"}]}";
        assertThat(post("/api/v1/review-tasks/" + run.task().id() + "/approve", run.token(),
                Map.of("reviewedPayload", reviewed), String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        return awaitStatus(run.owner(), run.runId(), "completed");
    }

    private SuggestionsView suggestions(Reviewed run) {
        ResponseEntity<SuggestionsView> response = get("/api/v1/runs/" + run.runId() + "/wording-suggestions",
                run.token(), SuggestionsView.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private void awaitSuggestions(Reviewed run, String status) {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(suggestions(run).status()).isEqualTo(status));
    }

    private long storedSuggestions(Reviewed run) {
        return jdbc.queryForObject("SELECT count(*) FROM dub_rule_suggestion WHERE run_id = ?", Long.class,
                run.runId());
    }

    @Test
    void theRunFinishesWhileTheAiIsAskedOnceAndARememberedPairReachesTheNextDraft() {
        CountDownLatch answer = new CountDownLatch(1);
        AtomicBoolean inTransaction = new AtomicBoolean();
        Reviewed run = waitingRun("wording-ready");
        givenAnswerAboutEdits(() -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            awaitLatch(answer);
            return answered("[{\"index\":1,\"zh\":\"家人们\",\"vi\":\"cả nhà ơi\"}]");
        });
        try {
            approve(run, EDITED);
            assertThat(suggestions(run)).isEqualTo(new SuggestionsView("looking", List.of()));
        } finally {
            answer.countDown();
        }

        awaitSuggestions(run, "ready");
        assertThat(suggestions(run).pairs()).containsExactly(new PairView("家人们", "cả nhà ơi", null, false));
        assertThat(inTransaction).isFalse();
        assertThat(asked(ABOUT_EDITS)).isOne();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM dub_rule WHERE owner_id = ?", Long.class,
                run.owner().id())).isZero();
        assertThat(post("/api/v1/dub-rules", run.token(), Map.of("zh", "家人们", "vi", "cả nhà ơi"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(suggestions(run).pairs())
                .containsExactly(new PairView("家人们", "cả nhà ơi", "cả nhà ơi", false));

        Reviewed next = waitingRun(run.owner(), run.token());
        assertThat(next.task().originalPayload())
                .contains("\"vi\":\"" + DRAFT + "\",\"rules\":[{\"zh\":\"家人们\",\"vi\":\"cả nhà ơi\"}]");
        assertThat(asked("Preferred wording: [{\"zh\":\"家人们\",\"vi\":\"cả nhà ơi\"}]")).isOne();

        UserView other = newUser("wording-other");
        String otherToken = loginAs(other);
        assertThat(post("/api/v1/dub-rules", otherToken, Map.of("zh", "家人们", "vi", "mọi người ơi"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(waitingRun(other, otherToken).task().originalPayload())
                .contains("\"rules\":[{\"zh\":\"家人们\",\"vi\":\"mọi người ơi\"}]")
                .doesNotContain("cả nhà ơi");
    }

    @Test
    void aFailingAiLeavesTheRunAloneAndDeletingTheRunDeletesTheSuggestions() {
        Reviewed run = waitingRun("wording-failed");
        givenAnswerAboutEdits(() -> failed(LlmJsonResult.Kind.QUOTA_EXCEEDED));

        RunView finished = approve(run, EDITED);

        assertThat(finished.steps().get(3).output()).contains(EDITED);
        awaitSuggestions(run, "failed");
        assertThat(suggestions(run).pairs()).isEmpty();
        assertThat(storedSuggestions(run)).isOne();

        jdbc.update("DELETE FROM review_task WHERE run_id = ?", run.runId());
        jdbc.update("DELETE FROM run_step WHERE run_id = ?", run.runId());
        jdbc.update("DELETE FROM workflow_run WHERE id = ?", run.runId());
        assertThat(storedSuggestions(run)).isZero();
    }

    @Test
    void anUnchangedOrRejectedReviewAsksNothingAndAForeignRunIsNotFound() {
        Reviewed unchanged = waitingRun("wording-unchanged");
        approve(unchanged, DRAFT);
        Reviewed rejected = waitingRun("wording-rejected");
        assertThat(post("/api/v1/review-tasks/" + rejected.task().id() + "/reject", rejected.token(), null,
                String.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        for (Reviewed run : List.of(unchanged, rejected)) {
            assertThat(suggestions(run)).isEqualTo(new SuggestionsView("none", List.of()));
            assertThat(storedSuggestions(run)).isZero();
        }
        assertThat(asked(ABOUT_EDITS)).isZero();

        for (UUID hidden : List.of(unchanged.runId(), UUID.randomUUID())) {
            assertThat(get("/api/v1/runs/" + hidden + "/wording-suggestions", rejected.token(), String.class)
                    .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

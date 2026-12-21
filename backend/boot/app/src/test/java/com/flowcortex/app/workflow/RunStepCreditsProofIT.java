package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.flowcortex.app.media.MediaWorkerSimulator;
import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * AC-18, backend half: a three-step workflow {@code fetch_video} to {@code llm.text} with a model pin to
 * {@code probe} on the fetched video runs to completion with this test as the worker, and what each step was charged
 * equals what it was estimated at, in the run read, in the workflow estimate and in the credit ledger.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=it-key",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class RunStepCreditsProofIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String PINNED_MODEL = "gemini-3.5-flash-lite";

    @MockitoBean
    private LlmClient llmClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin amqpAdmin;

    record StartRequest(String input) {
    }

    record StepView(UUID id, int stepOrder, String type, String status, Long chargedCredits, Long estimatedCredits) {
    }

    record RunReadView(UUID id, String status, Long chargedCredits, List<StepView> steps) {
    }

    record EstimateLine(UUID stepId, int stepOrder, String type, Long credits) {
    }

    record EstimateView(long totalCredits, boolean complete, List<EstimateLine> steps) {
    }

    @BeforeEach
    void emptyTheQueuesThisTestReads() {
        for (String queue : List.of("media.fetch.jobs", "media.jobs", "media.results.dlq")) {
            amqpAdmin.purgeQueue(queue, false);
        }
        jdbc.update("INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, maker_label, "
                + "mode, enabled, not_implemented, tier) VALUES ('llm.text', ?, 'gemini', 'Google', 'Google', "
                + "'text', true, false, 'cheap') ON CONFLICT (capability, model_key) DO UPDATE SET enabled = true, "
                + "not_implemented = false, mode = 'text'", PINNED_MODEL);
        ensureRate("per_1m_tokens_in", 500);
        ensureRate("per_1m_tokens_out", 2000);
    }

    private void ensureRate(String unit, int creditsPerUnit) {
        Integer existing = jdbc.queryForObject("SELECT count(*) FROM rate_card WHERE rate_card_ref = 'text' "
                + "AND pricing_unit = ? AND provider_key = 'gemini' AND model_key = ? AND effective_to IS NULL",
                Integer.class, unit, PINNED_MODEL);
        if (existing == null || existing == 0) {
            jdbc.update("INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, "
                    + "credits_per_unit, markup_pct, effective_from) VALUES (?, 'text', ?, 'gemini', ?, ?, 0, "
                    + "TIMESTAMPTZ '2026-10-18 00:00:00+00')", UUID.randomUUID(), unit, PINNED_MODEL, creditsPerUnit);
        }
    }

    @Test
    void aFetchPinnedLlmAndProbeRunCompletesAndEachStepIsChargedItsEstimate() {
        UserView member = newUser("proof-run-credits");
        await(() -> jdbc.queryForObject("SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = 1000 WHERE user_id = ?", member.id());
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("Fetch", "fetch_video", null, "{\"url\":\"https://example.com/clip.mp4\"}"),
                new NewWorkflowStep("Summarize", "llm.text", null,
                        "{\"prompt\":\"Summarize the clip\",\"model\":\"" + PINNED_MODEL + "\"}"),
                new NewWorkflowStep("Inspect", "probe", null,
                        "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"media\"}]}"));
        when(llmClient.generateText(any())).thenReturn(new LlmTextResult.Answered("a summary", PINNED_MODEL, 1000, 500));
        String token = loginAs(member);
        EstimateView estimate = get("/api/v1/workflows/" + workflow.id() + "/estimate", token, EstimateView.class)
                .getBody();
        assertThat(estimate.complete()).isTrue();

        ResponseEntity<RunReadView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRequest("go"), RunReadView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        UUID fetchStep = started.getBody().steps().get(0).id();
        UUID probeStep = started.getBody().steps().get(2).id();
        MediaWorkerSimulator worker = new MediaWorkerSimulator(rabbit);
        worker.receiveJob("media.fetch.jobs", fetchStep, TIMEOUT);
        worker.publish("result", completedResult(runId, fetchStep, 1, "video", "video/mp4", "audio", "audio/wav"),
                runId);
        worker.receiveJob("media.jobs", probeStep, TIMEOUT);
        worker.publish("result", completedResult(runId, probeStep, 3, "video-details.json", "application/json"),
                runId);

        RunView finished = awaitTerminal(member.id(), runId);
        assertThat(finished.status()).isEqualTo("completed");
        assertThat(finished.steps()).extracting(step -> step.status()).containsOnly("completed");

        RunReadView read = get("/api/v1/runs/" + runId, token, RunReadView.class).getBody();
        Map<Integer, Long> estimateByOrder = new java.util.HashMap<>();
        estimate.steps().forEach(line -> estimateByOrder.put(line.stepOrder(), line.credits()));
        Map<UUID, Long> ledgerByStep = new java.util.HashMap<>();
        jdbc.query("SELECT run_step_id, SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END) AS charged "
                + "FROM credit_ledger WHERE run_id = ? AND run_step_id IS NOT NULL GROUP BY run_step_id",
                row -> {
                    ledgerByStep.put(row.getObject("run_step_id", UUID.class), row.getLong("charged"));
                }, runId);
        assertThat(read.steps()).hasSize(3);
        for (StepView step : read.steps()) {
            Long lineCredits = estimateByOrder.get(step.stepOrder());
            assertThat(lineCredits).as("estimate line of step %d", step.stepOrder()).isNotNull();
            assertThat(step.estimatedCredits()).as("estimate of %s", step.type()).isEqualTo(lineCredits);
            assertThat(step.chargedCredits()).as("charge of %s", step.type()).isEqualTo(lineCredits);
            assertThat(step.chargedCredits()).as("ledger of %s", step.type())
                    .isEqualTo(ledgerByStep.getOrDefault(step.id(), 0L));
        }
        assertThat(read.steps().get(0).chargedCredits()).isZero();
        assertThat(read.steps().get(1).chargedCredits()).isPositive();
        assertThat(read.steps().get(2).chargedCredits()).isPositive();
        assertThat(read.chargedCredits()).isEqualTo(estimate.totalCredits());
        assertThat(read.steps().stream().mapToLong(StepView::chargedCredits).sum()).isEqualTo(read.chargedCredits());
    }

    private static String completedResult(UUID runId, UUID stepId, int order, String name, String mime) {
        return completedResult(runId, stepId, order, name, mime, null, null);
    }

    private static String completedResult(UUID runId, UUID stepId, int order, String name, String mime,
            String secondName, String secondMime) {
        StringBuilder outputs = new StringBuilder(output(runId, order, name, mime));
        if (secondName != null) {
            outputs.append(',').append(output(runId, order, secondName, secondMime));
        }
        return "{\"schemaVersion\":\"1\",\"jobId\":\"" + stepId + "\",\"runId\":\"" + runId + "\","
                + "\"attempt\":1,\"deliveryCount\":0,\"status\":\"completed\",\"outputs\":[" + outputs + "],"
                + "\"data\":{\"durationMs\":1000},\"finishedAt\":\"" + Instant.now()
                + "\",\"workerId\":\"test-worker\"}";
    }

    private static String output(UUID runId, int order, String name, String mime) {
        return "{\"name\":\"" + name + "\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"runs/" + runId
                + "/steps/" + order + "/attempts/1/" + name + "\",\"mime\":\"" + mime + "\",\"bytes\":42}";
    }

    private static void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(TIMEOUT);
        while (!condition.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Condition not met within " + TIMEOUT);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting", e);
            }
        }
    }
}

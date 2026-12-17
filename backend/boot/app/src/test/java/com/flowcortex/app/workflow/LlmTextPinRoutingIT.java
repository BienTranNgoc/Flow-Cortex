package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.catalog.ModelCatalogService;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunStepView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** End-to-end pin routing, credit pre-check and completion billing for {@code llm.text}. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=it-key",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class LlmTextPinRoutingIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String DEFAULT_MODEL = "gemini-3.8-flash";
    private static final String LITE_MODEL = "gemini-3.5-flash-lite";
    private static final String CHEAP_EXTRA_MODEL = "gemini-3.4-flash-lite";
    private static final String PREMIUM_MODEL = "gemini-3.8-pro";
    private static final ObjectMapper JSON = new ObjectMapper();

    @MockitoBean
    private LlmClient llmClient;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ModelCatalogService catalog;

    record StartRequest(String input) {
    }

    record StartedRunView(UUID id, String status) {
    }

    record ProblemView(int status, String detail, String code, Long balance, Long required,
            Map<String, String> errors) {
    }

    @BeforeEach
    void restoreSeededCatalogAndRates() {
        resetCatalogAndRates();
    }

    @AfterEach
    void cleanUpCatalogAndRates() {
        resetCatalogAndRates();
    }

    private void resetCatalogAndRates() {
        jdbcTemplate.update("UPDATE capability_catalog SET enabled = true WHERE capability = 'llm.text'");
        jdbcTemplate.update("DELETE FROM model_catalog WHERE capability = 'llm.text' "
                + "AND model_key NOT IN (?, ?)", LITE_MODEL, DEFAULT_MODEL);
        jdbcTemplate.update("INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, "
                + "maker_label, mode, enabled, not_implemented, tier) VALUES "
                + "('llm.text', ?, 'gemini', 'Google', 'Google', 'text', true, false, 'cheap'), "
                + "('llm.text', ?, 'gemini', 'Google', 'Google', 'text', true, false, 'standard') "
                + "ON CONFLICT (capability, model_key) DO UPDATE SET enabled = true, not_implemented = false, "
                + "mode = 'text', tier = EXCLUDED.tier", LITE_MODEL, DEFAULT_MODEL);
        jdbcTemplate.update("DELETE FROM rate_card WHERE rate_card_ref = 'text' "
                + "AND model_key NOT IN (?, ?)", LITE_MODEL, DEFAULT_MODEL);
        ensureTextRates(LITE_MODEL, 500, 2000);
        ensureTextRates(DEFAULT_MODEL, 2000, 8000);
        catalog.switchCapability("llm.text", true);
    }

    private void ensureTextRates(String modelKey, int inPerMillion, int outPerMillion) {
        ensureRateRow(modelKey, "per_1m_tokens_in", inPerMillion);
        ensureRateRow(modelKey, "per_1m_tokens_out", outPerMillion);
    }

    private void ensureRateRow(String modelKey, String unit, int creditsPerUnit) {
        Integer existing = jdbcTemplate.queryForObject("SELECT count(*) FROM rate_card "
                + "WHERE rate_card_ref = 'text' AND pricing_unit = ? AND provider_key = 'gemini' "
                + "AND model_key = ? AND effective_to IS NULL", Integer.class, unit, modelKey);
        if (existing != null && existing > 0) {
            return;
        }
        jdbcTemplate.update("INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, "
                + "credits_per_unit, markup_pct, effective_from) "
                + "VALUES (?, 'text', ?, 'gemini', ?, ?, 0, TIMESTAMPTZ '2026-10-18 00:00:00+00')",
                UUID.randomUUID(), unit, modelKey, creditsPerUnit);
    }

    private void seedExtraTextModel(String modelKey, String tier, int inPerMillion, int outPerMillion) {
        jdbcTemplate.update("INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, "
                + "maker_label, mode, enabled, not_implemented, tier) "
                + "VALUES ('llm.text', ?, 'gemini', 'Google', 'Google', 'text', true, false, ?) "
                + "ON CONFLICT (capability, model_key) DO UPDATE SET enabled = true, not_implemented = false, "
                + "mode = 'text', tier = EXCLUDED.tier", modelKey, tier);
        ensureTextRates(modelKey, inPerMillion, outPerMillion);
        catalog.switchCapability("llm.text", true);
    }

    private void replaceSingleStepConfig(UUID workflowId, String configJson) {
        int updated = jdbcTemplate.update("UPDATE workflow_step SET config = CAST(? AS jsonb) WHERE workflow_id = ?",
                configJson, workflowId);
        assertThat(updated).isEqualTo(1);
    }

    @Test
    void unpinnedStepUsesDefaultModelAndDebitsActualTokenCostAtCompletion() throws Exception {
        UserView member = memberWithBalance("llm-unpinned", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Summarize this note\"}"));
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("Summary text", DEFAULT_MODEL, 2000, 1000));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("ignored"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        RunView finished = awaitTerminal(member.id(), runId);
        assertThat(finished.status()).isEqualTo("completed");
        RunStepView step = finished.steps().get(0);
        assertThat(step.status()).isEqualTo("completed");

        ArgumentCaptor<LlmTextRequest> captor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(captor.capture());
        assertThat(captor.getValue().model()).isEqualTo(DEFAULT_MODEL);
        assertThat(captor.getValue().userText()).isEqualTo("Summarize this note");

        JsonNode output = JSON.readTree(step.output());
        assertThat(output.path("text").asText()).isEqualTo("Summary text");
        assertThat(output.path("model").asText()).isEqualTo(DEFAULT_MODEL);
        assertThat(output.path("provider").asText()).isEqualTo("gemini");
        assertThat(output.path("usage").path("inputTokens").asInt()).isEqualTo(2000);
        assertThat(output.path("usage").path("outputTokens").asInt()).isEqualTo(1000);

        await(() -> balance(member) == 38);
        assertThat(ledgerCount(runId)).isEqualTo(1);
    }

    @Test
    void explicitModelPinRoutesAndBillsThatExactModel() {
        UserView member = memberWithBalance("llm-model-pin", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null,
                        "{\"prompt\":\"Tag this\",\"model\":\"" + LITE_MODEL + "\"}"));
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("tagged", LITE_MODEL, 4000, 2000));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("input"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView finished = awaitTerminal(member.id(), started.getBody().id());
        assertThat(finished.status()).isEqualTo("completed");

        ArgumentCaptor<LlmTextRequest> captor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(captor.capture());
        assertThat(captor.getValue().model()).isEqualTo(LITE_MODEL);
        await(() -> balance(member) == 44);
    }

    @Test
    void explicitTierPinSelectsLowestModelKeyInTier() {
        seedExtraTextModel(CHEAP_EXTRA_MODEL, "cheap", 500, 2000);
        UserView member = memberWithBalance("llm-tier-pin", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Cheap task\",\"tier\":\"cheap\"}"));
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("cheap answer", CHEAP_EXTRA_MODEL, 2000, 1000));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("input"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView finished = awaitTerminal(member.id(), started.getBody().id());
        assertThat(finished.status()).isEqualTo("completed");

        ArgumentCaptor<LlmTextRequest> captor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(captor.capture());
        assertThat(captor.getValue().model()).isEqualTo(CHEAP_EXTRA_MODEL);
        await(() -> balance(member) == 47);
    }

    @Test
    void blankAndWhitespacePinsFallBackToDefaultModel() {
        UserView member = memberWithBalance("llm-blank-pins", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Blank pins\"}"));
        replaceSingleStepConfig(workflow.id(), "{\"prompt\":\"Blank pins\",\"model\":\"\",\"tier\":\"   \"}");
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("default answer", DEFAULT_MODEL, 1000, 500));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("input"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView finished = awaitTerminal(member.id(), started.getBody().id());
        assertThat(finished.status()).isEqualTo("completed");

        ArgumentCaptor<LlmTextRequest> captor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(captor.capture());
        assertThat(captor.getValue().model()).isEqualTo(DEFAULT_MODEL);
        await(() -> balance(member) == 44);
    }

    @Test
    void legacyDualPinHonoursModelForBothRoutingAndBilling() {
        UserView member = memberWithBalance("llm-dual-pin", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Dual pin\"}"));
        replaceSingleStepConfig(workflow.id(),
                "{\"prompt\":\"Dual pin\",\"model\":\"" + LITE_MODEL + "\",\"tier\":\"standard\"}");
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("lite wins", LITE_MODEL, 4000, 2000));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("input"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView finished = awaitTerminal(member.id(), started.getBody().id());
        assertThat(finished.status()).isEqualTo("completed");

        ArgumentCaptor<LlmTextRequest> captor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(captor.capture());
        assertThat(captor.getValue().model()).isEqualTo(LITE_MODEL);
        await(() -> balance(member) == 44);
    }

    @Test
    void disabledUnknownAndNonTextPinnedModelsFailPreCallWith422AndZeroCharge() {
        UserView member = memberWithBalance("llm-bad-model", 50);
        String token = loginAs(member);
        WorkflowView disabledWorkflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null,
                        "{\"prompt\":\"Hi\",\"model\":\"" + LITE_MODEL + "\"}"));
        jdbcTemplate.update("UPDATE model_catalog SET enabled = false WHERE capability = 'llm.text' "
                + "AND model_key = ?", LITE_MODEL);
        catalog.switchCapability("llm.text", true);

        ResponseEntity<ProblemView> disabled = post("/api/v1/workflows/" + disabledWorkflow.id() + "/runs",
                token, new StartRequest("input"), ProblemView.class);
        assertThat(disabled.getStatusCode().value()).isEqualTo(422);
        assertThat(disabled.getBody().code()).isEqualTo("MODEL_UNRESOLVED");

        resetCatalogAndRates();

        WorkflowView unknownWorkflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Hi\"}"));
        replaceSingleStepConfig(unknownWorkflow.id(), "{\"prompt\":\"Hi\",\"model\":\"gemini-does-not-exist\"}");
        ResponseEntity<ProblemView> unknown = post("/api/v1/workflows/" + unknownWorkflow.id() + "/runs",
                token, new StartRequest("input"), ProblemView.class);
        assertThat(unknown.getStatusCode().value()).isEqualTo(422);
        assertThat(unknown.getBody().code()).isEqualTo("MODEL_UNRESOLVED");

        WorkflowView nonTextWorkflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Hi\"}"));
        replaceSingleStepConfig(nonTextWorkflow.id(), "{\"prompt\":\"Hi\",\"model\":\"gemini-2.5-flash-image\"}");
        ResponseEntity<ProblemView> nonText = post("/api/v1/workflows/" + nonTextWorkflow.id() + "/runs",
                token, new StartRequest("input"), ProblemView.class);
        assertThat(nonText.getStatusCode().value()).isEqualTo(422);
        assertThat(nonText.getBody().code()).isEqualTo("MODEL_UNRESOLVED");

        verify(llmClient, never()).generateText(any());
        verify(llmClient, never()).generateJson(any());
        assertThat(balance(member)).isEqualTo(50);
    }

    @Test
    void unknownAndEmptyTierPinsFailPreCallWith422AndZeroCharge() {
        UserView member = memberWithBalance("llm-bad-tier", 50);
        String token = loginAs(member);

        WorkflowView unknownTierWorkflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Hi\"}"));
        replaceSingleStepConfig(unknownTierWorkflow.id(), "{\"prompt\":\"Hi\",\"tier\":\"ultra\"}");
        ResponseEntity<ProblemView> unknown = post("/api/v1/workflows/" + unknownTierWorkflow.id() + "/runs",
                token, new StartRequest("input"), ProblemView.class);
        assertThat(unknown.getStatusCode().value()).isEqualTo(422);
        assertThat(unknown.getBody().code()).isEqualTo("MODEL_UNRESOLVED");

        WorkflowView emptyTierWorkflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Hi\"}"));
        replaceSingleStepConfig(emptyTierWorkflow.id(), "{\"prompt\":\"Hi\",\"tier\":\"premium\"}");
        ResponseEntity<ProblemView> empty = post("/api/v1/workflows/" + emptyTierWorkflow.id() + "/runs",
                token, new StartRequest("input"), ProblemView.class);
        assertThat(empty.getStatusCode().value()).isEqualTo(422);
        assertThat(empty.getBody().code()).isEqualTo("MODEL_UNRESOLVED");

        verify(llmClient, never()).generateText(any());
        verify(llmClient, never()).generateJson(any());
        assertThat(balance(member)).isEqualTo(50);
    }

    @Test
    void lowBalanceCoveringDefaultButBelowPinnedPremiumModelFailsPreCallWithInsufficientCredits() {
        seedExtraTextModel(PREMIUM_MODEL, "premium", 50_000, 100_000);
        UserView member = memberWithBalance("llm-low-balance", 10);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null,
                        "{\"prompt\":\"Premium analysis\",\"model\":\"" + PREMIUM_MODEL + "\"}"));

        ResponseEntity<ProblemView> refused = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("input"), ProblemView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(refused.getBody().code()).isEqualTo("INSUFFICIENT_CREDITS");
        assertThat(refused.getBody().balance()).isEqualTo(10L);
        assertThat(refused.getBody().required()).isEqualTo(100L);
        assertThat(runCount(workflow.id())).isZero();
        assertThat(balance(member)).isEqualTo(10);
        verify(llmClient, never()).generateText(any());
    }

    @Test
    void providerErrorMarksStepErrorWithSanitizedMessageAndChargesZeroCredits() {
        UserView member = memberWithBalance("llm-provider-fail", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"Secret prompt payload\"}"));
        when(llmClient.generateText(any())).thenReturn(new LlmTextResult.Failed(LlmJsonResult.Kind.TIMEOUT));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("input"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        RunView finished = awaitTerminal(member.id(), runId);
        assertThat(finished.status()).isEqualTo("error");
        RunStepView step = finished.steps().get(0);
        assertThat(step.status()).isEqualTo("error");
        assertThat(step.errorCode()).isEqualTo("provider_timeout");
        assertThat(step.errorMessage()).isEqualTo("LLM provider timed out").doesNotContain("Secret prompt");
        assertThat(balance(member)).isEqualTo(50);
        assertThat(ledgerCount(runId)).isZero();
    }

    @Test
    void emptyPromptAndBlankInputFailWithEmptyPromptZeroProviderCallsAndZeroCharge() {
        UserView member = memberWithBalance("llm-empty-prompt", 50);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("gen", "llm.text", null, "{\"prompt\":\"   \"}"));

        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs",
                loginAs(member), new StartRequest("   "), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        RunView finished = awaitTerminal(member.id(), runId);
        assertThat(finished.status()).isEqualTo("error");
        RunStepView step = finished.steps().get(0);
        assertThat(step.status()).isEqualTo("error");
        assertThat(step.errorCode()).isEqualTo("EMPTY_PROMPT");
        verify(llmClient, never()).generateText(any());
        verify(llmClient, never()).generateJson(any());
        assertThat(balance(member)).isEqualTo(50);
        assertThat(ledgerCount(runId)).isZero();
    }

    private UserView memberWithBalance(String prefix, long balance) {
        UserView member = newUser(prefix);
        await(() -> jdbcTemplate.queryForObject("SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id()) == 1);
        jdbcTemplate.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    private long balance(UserView member) {
        return jdbcTemplate.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id());
    }

    private long runCount(UUID workflowId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflowId);
    }

    private long ledgerCount(UUID runId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM credit_ledger WHERE run_id = ?", Long.class, runId);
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

package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.workflow.application.provider.DubProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

class LlmTextStepExecutorTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ModelResolution.Resolved FLASH =
            new ModelResolution.Resolved("llm.text", "gemini-2.5-flash", "gemini", "text");
    private static final DubProperties DUB = new DubProperties(
            true, 15.0, 1.2, Map.of("vi", "v"), new DubProperties.Pool(4, 16));

    private final LlmClient llmClient = mock(LlmClient.class);
    private final ModelCatalog modelCatalog = mock(ModelCatalog.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<StepExecutor> executors = mock(ObjectProvider.class);
    private final LlmTextStepExecutor executor = new LlmTextStepExecutor(
            llmClient, modelCatalog, LlmTextProperties.DEFAULTS, DUB, executors);

    private static StepContext context(String input, String config) {
        return new StepContext(UUID.randomUUID(), UUID.randomUUID(), 1, "llm.text", (short) 1, input, config, null);
    }

    @Test
    void declaresInlineProviderModelRoutedAndCompletionCharged() {
        when(executors.stream()).thenReturn(Stream.of(executor));

        assertThat(executor.type()).isEqualTo("llm.text");
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.INLINE);
        assertThat(executor.pool()).isEqualTo(StepExecutor.Pool.PROVIDER);
        assertThat(executor.routesModel()).isTrue();
        assertThat(executor.chargesOnCompletion()).isTrue();
        assertThat(executor.maxRuntime()).isEqualTo(Duration.ofMinutes(2));
        assertThat(executor.queueTimeout(Duration.ofSeconds(30)))
                .isEqualTo(Duration.ofSeconds(30).plus(DUB.pool().queueWait(Duration.ofMinutes(2))));
    }

    @Test
    void executesPlainTextUsingConfigPromptAndRecordsCompletionRateLines() throws Exception {
        when(modelCatalog.resolve(any(ModelResolveRequest.class))).thenReturn(FLASH);
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("Hello back!", "gemini-2.5-flash", 42, 18));

        StepContext ctx = context("ignored input",
                "{\"prompt\":\"Say hello\",\"systemInstruction\":\"Be friendly\",\"temperature\":0.3,"
                        + "\"maxOutputTokens\":512}");
        String raw = executor.execute(ctx);

        ArgumentCaptor<LlmTextRequest> reqCaptor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(reqCaptor.capture());
        assertThat(reqCaptor.getValue()).isEqualTo(
                new LlmTextRequest("gemini-2.5-flash", "Be friendly", "Say hello", 0.3, 512));

        JsonNode out = JSON.readTree(raw);
        assertThat(out.path("text").asText()).isEqualTo("Hello back!");
        assertThat(out.path("model").asText()).isEqualTo("gemini-2.5-flash");
        assertThat(out.path("provider").asText()).isEqualTo("gemini");
        assertThat(out.path("usage").path("inputTokens").asInt()).isEqualTo(42);
        assertThat(out.path("usage").path("outputTokens").asInt()).isEqualTo(18);
        assertThat(ctx.completionRateLines()).isEqualTo(
                TextCall.lines(new TextModel("gemini", "gemini-2.5-flash"), 42, 18));
    }

    @Test
    void fallsBackToStepInputWhenConfigPromptIsAbsentOrBlank() throws Exception {
        when(modelCatalog.resolve(any(ModelResolveRequest.class))).thenReturn(FLASH);
        when(llmClient.generateText(any())).thenReturn(
                new LlmTextResult.Answered("Result", "gemini-2.5-flash", 10, 5));

        StepContext ctx = context("Prompt from upstream step", "{\"prompt\":\"   \"}");
        executor.execute(ctx);

        ArgumentCaptor<LlmTextRequest> reqCaptor = ArgumentCaptor.forClass(LlmTextRequest.class);
        verify(llmClient).generateText(reqCaptor.capture());
        assertThat(reqCaptor.getValue().userText()).isEqualTo("Prompt from upstream step");
    }

    @Test
    void executesJsonModeWithSchemaAndRecordsCompletionRateLines() throws Exception {
        ModelResolution.Resolved pro = new ModelResolution.Resolved("llm.text", "gemini-2.5-pro", "gemini", "text");
        when(modelCatalog.resolve(any(ModelResolveRequest.class))).thenReturn(pro);
        when(llmClient.generateJson(any())).thenReturn(
                new LlmJsonResult.Answered("{\"title\":\"Launch\"}", "gemini-2.5-pro", 120, 35));

        StepContext ctx = context("Write a title",
                "{\"outputFormat\":\"json\",\"responseSchema\":{\"type\":\"object\"},\"model\":\"gemini-2.5-pro\"}");
        String raw = executor.execute(ctx);

        ArgumentCaptor<ModelResolveRequest> resolveCaptor = ArgumentCaptor.forClass(ModelResolveRequest.class);
        verify(modelCatalog).resolve(resolveCaptor.capture());
        assertThat(resolveCaptor.getValue()).isEqualTo(
                new ModelResolveRequest("llm.text", "gemini-2.5-pro", null, "gemini-3.8-flash", true));

        ArgumentCaptor<LlmJsonRequest> reqCaptor = ArgumentCaptor.forClass(LlmJsonRequest.class);
        verify(llmClient).generateJson(reqCaptor.capture());
        assertThat(reqCaptor.getValue().model()).isEqualTo("gemini-2.5-pro");
        assertThat(reqCaptor.getValue().responseSchemaJson()).isEqualTo("{\"type\":\"object\"}");

        JsonNode out = JSON.readTree(raw);
        assertThat(out.path("json").path("title").asText()).isEqualTo("Launch");
        assertThat(out.path("model").asText()).isEqualTo("gemini-2.5-pro");
        assertThat(out.path("provider").asText()).isEqualTo("gemini");
        assertThat(out.path("usage").path("inputTokens").asInt()).isEqualTo(120);
        assertThat(out.path("usage").path("outputTokens").asInt()).isEqualTo(35);
        assertThat(ctx.completionRateLines()).isEqualTo(
                TextCall.lines(new TextModel("gemini", "gemini-2.5-pro"), 120, 35));
    }

    @Test
    void failsWithEmptyPromptAndZeroChargeWhenPromptAndInputAreBlank() {
        StepContext ctx = context("   ", "{\"prompt\":\"\"}");

        assertThatThrownBy(() -> executor.execute(ctx))
                .isInstanceOfSatisfying(StepFailedException.class, e -> {
                    assertThat(e.code()).isEqualTo("EMPTY_PROMPT");
                });
        verifyNoInteractions(modelCatalog, llmClient);
        assertThat(ctx.completionRateLines()).isEmpty();
    }

    @Test
    void failsWithModelUnresolvedAndZeroChargeWhenCatalogRefuses() {
        when(modelCatalog.resolve(any(ModelResolveRequest.class))).thenReturn(
                new ModelResolution.Refused(ModelResolution.Code.NO_MODEL_IN_TIER, "llm.text", List.of()));
        StepContext ctx = context("Secret prompt body", "{\"tier\":\"ultra\"}");

        assertThatThrownBy(() -> executor.execute(ctx))
                .isInstanceOfSatisfying(StepFailedException.class, e -> {
                    assertThat(e.code()).isEqualTo("MODEL_UNRESOLVED");
                    assertThat(e.getMessage()).doesNotContain("Secret prompt body");
                });
        verifyNoInteractions(llmClient);
        assertThat(ctx.completionRateLines()).isEmpty();
    }

    @Test
    void failsWithConfigInvalidWhenRuntimeConfigIsBroken() {
        StepContext ctx = context("hello", "{\"unknownKey\":true}");

        assertThatThrownBy(() -> executor.execute(ctx))
                .isInstanceOfSatisfying(StepFailedException.class, e ->
                        assertThat(e.code()).isEqualTo("llm_config_invalid"));
        verifyNoInteractions(modelCatalog, llmClient);
        assertThat(ctx.completionRateLines()).isEmpty();
    }

    @Test
    void blockedTextOrJsonAnswerMapsToProviderRequestFailedWithZeroCharge() {
        when(modelCatalog.resolve(any(ModelResolveRequest.class))).thenReturn(FLASH);
        when(llmClient.generateText(any())).thenReturn(new LlmTextResult.Blocked("SAFETY"));
        when(llmClient.generateJson(any())).thenReturn(new LlmJsonResult.Blocked("SAFETY"));

        StepContext textCtx = context("Secret user text", "{}");
        assertThatThrownBy(() -> executor.execute(textCtx))
                .isInstanceOfSatisfying(StepFailedException.class, e -> {
                    assertThat(e.code()).isEqualTo("provider_request_failed");
                    assertThat(e.getMessage()).doesNotContain("Secret user text");
                });
        assertThat(textCtx.completionRateLines()).isEmpty();

        StepContext jsonCtx = context("Secret json text", "{\"outputFormat\":\"json\"}");
        assertThatThrownBy(() -> executor.execute(jsonCtx))
                .isInstanceOfSatisfying(StepFailedException.class, e ->
                        assertThat(e.code()).isEqualTo("provider_request_failed"));
        assertThat(jsonCtx.completionRateLines()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "TIMEOUT, provider_timeout",
            "QUOTA_EXCEEDED, provider_quota_exceeded",
            "UNREACHABLE, provider_unavailable",
            "UPSTREAM, provider_unavailable",
            "REJECTED, provider_request_failed",
            "UNUSABLE, provider_response_invalid"
    })
    void mapsAllProviderFailureKindsWithZeroCompletionRateLines(LlmJsonResult.Kind kind, String expectedCode) {
        when(modelCatalog.resolve(any(ModelResolveRequest.class))).thenReturn(FLASH);
        when(llmClient.generateText(any())).thenReturn(new LlmTextResult.Failed(kind));
        when(llmClient.generateJson(any())).thenReturn(new LlmJsonResult.Failed(kind));

        StepContext textCtx = context("hello", "{}");
        assertThatThrownBy(() -> executor.execute(textCtx))
                .isInstanceOfSatisfying(StepFailedException.class, e ->
                        assertThat(e.code()).isEqualTo(expectedCode));
        assertThat(textCtx.completionRateLines()).isEmpty();

        StepContext jsonCtx = context("hello", "{\"outputFormat\":\"json\"}");
        assertThatThrownBy(() -> executor.execute(jsonCtx))
                .isInstanceOfSatisfying(StepFailedException.class, e ->
                        assertThat(e.code()).isEqualTo(expectedCode));
        assertThat(jsonCtx.completionRateLines()).isEmpty();
    }
}

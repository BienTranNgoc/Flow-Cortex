package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort.JsonAttempt;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OllamaModelPortTest {

    private static final String BASE = "http://ollama.test/v1";
    private static final String MODEL = "ollama/qwen2.5:3b";
    private static final String TAG = "qwen2.5:3b";
    private static final String URL = BASE + "/chat/completions";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ANSWER = """
            {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"{\\"a\\":1}"}}],
             "model":"qwen2.5:3b","usage":{"prompt_tokens":120,"completion_tokens":40}}
            """;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AtomicReference<MockClientHttpRequest> sent = new AtomicReference<>();

    private OllamaModelPort port(String baseUrl) {
        return new OllamaModelPort(new OllamaProperties(baseUrl), timeout -> builder.build());
    }

    private static Slot slot(String thinking) {
        return new Slot(List.of(MODEL), 1, List.of(), Duration.ofSeconds(10), thinking, null);
    }

    private static JsonAttempt attempt(String instruction, String text, String schema, String thinking) {
        return new JsonAttempt("s", MODEL, new LlmSlotRequest("s", instruction, text, schema, null),
                schema == null ? null : JSON.readTree(schema), slot(thinking));
    }

    private void ollamaAnswers(HttpStatus status, String body) {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(request -> sent.set((MockClientHttpRequest) request))
                .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private JsonNode sentBody() {
        return JSON.readTree(sent.get().getBodyAsString());
    }

    private AttemptResult<LlmJsonResult> call(String schema) {
        return port(BASE).sendJson(attempt("I", "T", schema, "off"));
    }

    @Test
    void theDefaultsBindWithNoSettings() {
        OllamaProperties bound = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("flowcortex.llm.ollama", OllamaProperties.class);

        assertThat(bound.hasBaseUrl()).isFalse();
        assertThat(new OllamaModelPort(bound, timeout -> builder.build()).keyed()).isFalse();
    }

    @Test
    void theBaseUrlBindsAndLosesItsTrailingSlash() {
        OllamaProperties bound = new Binder(new MapConfigurationPropertySource(
                Map.of("flowcortex.llm.ollama.base-url", " http://ollama:11434/v1/ ")))
                .bindOrCreate("flowcortex.llm.ollama", OllamaProperties.class);

        assertThat(bound.hasBaseUrl()).isTrue();
        assertThat(bound.endpoint()).isEqualTo("http://ollama:11434/v1");
    }

    @Test
    void keyedIsTrueOnlyWithABaseUrl() {
        assertThat(port(BASE).keyed()).isTrue();
        assertThat(port("").keyed()).isFalse();
        assertThat(port("   ").keyed()).isFalse();
        assertThat(port(null).keyed()).isFalse();
    }

    @Test
    void theRequestPostsTheBareTagWithASchemaAndNoAuthOrThinking() {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    sent.set((MockClientHttpRequest) request);
                    assertThat(request.getHeaders().containsHeader("Authorization")).isFalse();
                })
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body(ANSWER));
        String schema = """
                {"type":"OBJECT","properties":{"a":{"type":"INTEGER","nullable":true}}}""";

        call(schema);

        JsonNode body = sentBody();
        assertThat(body.path("model").asString()).isEqualTo(TAG);
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(body.path("messages").get(0).path("content").asString()).isEqualTo("I");
        assertThat(body.path("messages").get(1).path("role").asString()).isEqualTo("user");
        assertThat(body.path("messages").get(1).path("content").asString()).isEqualTo("T");
        JsonNode format = body.path("response_format");
        assertThat(format.path("type").asString()).isEqualTo("json_schema");
        assertThat(format.path("json_schema").path("schema")).isEqualTo(JSON.readTree("""
                {"type":"object","properties":{"a":{"type":["integer","null"]}}}"""));
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(4096);
        assertThat(body.path("reasoning_effort").asString()).isEqualTo("none");
        assertThat(body.has("thinking")).isFalse();
        server.verify();
    }

    @Test
    void aPromptThatMayNotFitTheWindowIsRefusedWithoutARequest() {
        AttemptResult<LlmJsonResult> result =
                port(BASE).sendJson(attempt("I", "1".repeat(16_384 - 4_096), null, "off"));

        assertThat(result.failure()).isEqualTo(Kind.REJECTED);
        assertThat(result.status()).isZero();
        assertThat(result.outcome()).isEqualTo("prompt_too_long");
        server.verify();
    }

    @Test
    void imagesAreSentAsPartsAfterTheQuestionEachBehindItsLabel() {
        ollamaAnswers(HttpStatus.OK, ANSWER);
        LlmSlotRequest request = new LlmSlotRequest("s", "I", "T", null, null, null, null,
                List.of(new LlmImage("product_1", "image/jpeg", new byte[]{1, 2, 3}),
                        new LlmImage("mc", "image/png", new byte[]{4, 5, 6})));

        port(BASE).sendJson(new JsonAttempt("s", MODEL, request, null, slot("off")));

        assertThat(sentBody().path("messages").get(1)).isEqualTo(JSON.readTree("""
                {"role":"user","content":[
                  {"type":"text","text":"T"},
                  {"type":"text","text":"product_1"},
                  {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,AQID"}},
                  {"type":"text","text":"mc"},
                  {"type":"image_url","image_url":{"url":"data:image/png;base64,BAUG"}}]}"""));
    }

    @Test
    void noSchemaSendsJsonObjectAndNoSystemMessageWithoutAnInstruction() {
        ollamaAnswers(HttpStatus.OK, ANSWER);

        port(BASE).sendJson(attempt(null, "T", null, null));

        JsonNode body = sentBody();
        assertThat(body.path("messages")).hasSize(1);
        assertThat(body.path("response_format").path("type").asString()).isEqualTo("json_object");
    }

    @Test
    void answerIsReadWithModelAndTokens() {
        ollamaAnswers(HttpStatus.OK, ANSWER);

        AttemptResult<LlmJsonResult> result = call(null);

        assertThat(result.result()).isEqualTo(new LlmJsonResult.Answered("{\"a\":1}", TAG, 120, 40));
        assertThat(result.failure()).isNull();
        assertThat(result.outcome()).isEqualTo("answered");
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.detail()).contains("input_tokens=120").contains("output_tokens=40");
    }

    @Test
    void lengthIsUnusable() {
        ollamaAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"length","message":{"role":"assistant","content":"{\\"a\\":"}}],
                 "usage":{"prompt_tokens":5,"completion_tokens":16384}}""");

        AttemptResult<LlmJsonResult> result = call(null);

        assertThat(result.failure()).isEqualTo(Kind.UNUSABLE);
        assertThat(result.outcome()).isEqualTo("unusable");
        assertThat(result.detail()).contains("finish_reason=length");
    }

    @Test
    void aStopAnswerWithNoContentIsUnusable() {
        ollamaAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":null}}]}""");

        assertThat(call(null).failure()).isEqualTo(Kind.UNUSABLE);
    }

    @Test
    void textThatIsNotJsonIsHandedBackForRepair() {
        ollamaAnswers(HttpStatus.OK, """
                {"model":"served-1","choices":[{"finish_reason":"stop","message":{"content":"```json {} ```"}}],
                 "usage":{"prompt_tokens":7,"completion_tokens":3}}""");

        AttemptResult<LlmJsonResult> result = call(null);

        assertThat(result.failure()).isEqualTo(Kind.UNUSABLE);
        assertThat(result.unparsed()).isEqualTo(new AttemptResult.Unparsed("```json {} ```", true, "served-1", 7, 3));
    }

    @Test
    void statusesMapLikeArk() {
        ollamaAnswers(HttpStatus.TOO_MANY_REQUESTS, "{\"error\":{\"message\":\"m\"}}");
        ollamaAnswers(HttpStatus.INTERNAL_SERVER_ERROR, "{}");
        ollamaAnswers(HttpStatus.NOT_FOUND, "{\"error\":{\"message\":\"model not found\"}}");
        ollamaAnswers(HttpStatus.BAD_REQUEST, "{\"error\":{\"message\":\"bad\"}}");
        ollamaAnswers(HttpStatus.OK, "this is not json");

        OllamaModelPort port = port(BASE);
        AttemptResult<LlmJsonResult> quota = port.sendJson(attempt(null, "T", null, null));
        AttemptResult<LlmJsonResult> upstream = port.sendJson(attempt(null, "T", null, null));
        AttemptResult<LlmJsonResult> notPulled = port.sendJson(attempt(null, "T", null, null));
        AttemptResult<LlmJsonResult> badRequest = port.sendJson(attempt(null, "T", null, null));
        AttemptResult<LlmJsonResult> unreadable = port.sendJson(attempt(null, "T", null, null));

        assertThat(quota.failure()).isEqualTo(Kind.QUOTA_EXCEEDED);
        assertThat(upstream.failure()).isEqualTo(Kind.UPSTREAM);
        assertThat(upstream.status()).isEqualTo(500);
        assertThat(notPulled.failure()).isEqualTo(Kind.REJECTED);
        assertThat(notPulled.status()).isEqualTo(404);
        assertThat(notPulled.outcome()).isEqualTo("config_error");
        assertThat(badRequest.failure()).isEqualTo(Kind.REJECTED);
        assertThat(unreadable.failure()).isEqualTo(Kind.UPSTREAM);
        assertThat(unreadable.result()).isNull();
    }

    @Test
    void transportFailuresAreTimeoutAndUnreachableAndLeakNeitherPromptNorUrl() {
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("read timed out")));
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("refused ollama.test")));

        OllamaModelPort port = port(BASE);
        AttemptResult<LlmJsonResult> timedOut = port.sendJson(attempt(null, "T", null, null));
        AttemptResult<LlmJsonResult> unreachable = port.sendJson(attempt(null, "T", null, null));

        assertThat(timedOut.failure()).isEqualTo(Kind.TIMEOUT);
        assertThat(timedOut.interrupted()).isFalse();
        assertThat(unreachable.failure()).isEqualTo(Kind.UNREACHABLE);
        assertThat(timedOut.detail() + unreachable.detail()).doesNotContain("ollama.test").doesNotContain("refused");
    }

    @Test
    void anInterruptedCallerIsReported() {
        server.expect(requestTo(URL)).andRespond(withException(new java.io.InterruptedIOException("x")));

        Thread.currentThread().interrupt();
        AttemptResult<LlmJsonResult> result;
        try {
            result = port(BASE).sendJson(attempt(null, "T", null, null));
        } finally {
            Thread.interrupted();
        }

        assertThat(result.interrupted()).isTrue();
        assertThat(result.outcome()).isEqualTo("interrupted");
    }

    @Test
    void speechIsUnsupported() {
        AttemptResult<?> result = port(BASE).sendSpeech("s", MODEL, "hello", "Kore");

        assertThat(result.failure()).isEqualTo(Kind.REJECTED);
        assertThat(result.result()).isNull();
        server.verify();
    }

    @Test
    void theRequestIsJson() {
        server.expect(requestTo(URL)).andExpect(header("Content-Type", "application/json"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body(ANSWER));

        assertThat(call(null).result()).isInstanceOf(LlmJsonResult.Answered.class);
        server.verify();
    }
}

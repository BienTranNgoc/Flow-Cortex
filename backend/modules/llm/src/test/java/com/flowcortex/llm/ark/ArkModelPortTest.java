package com.flowcortex.llm.ark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort.JsonAttempt;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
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

class ArkModelPortTest {

    private static final String KEY = "test-only-ark-key";
    private static final String MODEL = "seed-2-0-mini-260428";
    private static final String URL = "https://ark.test/api/v3/chat/completions";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ANSWER = """
            {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"{\\"a\\":1}"}}],
             "model":"seed-2-0-mini-260428","usage":{"prompt_tokens":120,"completion_tokens":30}}
            """;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AtomicReference<String> requestUri = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    private ArkModelPort port(String key, String... strictModels) {
        ArkProperties properties = new ArkProperties(key, "https://ark.test/api/v3", List.of(strictModels));
        return new ArkModelPort(properties, timeout -> builder.build());
    }

    private static Slot slot(String thinking) {
        return new Slot(List.of(MODEL), 1, List.of(), Duration.ofSeconds(10), thinking, null);
    }

    private static JsonAttempt attempt(String instruction, String text, String schema, Double temperature,
            String thinking) {
        return new JsonAttempt("s", MODEL, new LlmSlotRequest("s", instruction, text, schema, temperature),
                schema == null ? null : JSON.readTree(schema), slot(thinking));
    }

    private void arkAnswers(HttpStatus status, String body) {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + KEY))
                .andExpect(request -> {
                    requestUri.set(request.getURI().toString());
                    requestBody.set(((MockClientHttpRequest) request).getBodyAsString());
                })
                .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private JsonNode sentBody() {
        return JSON.readTree(requestBody.get());
    }

    private static Kind failureOf(AttemptResult<LlmJsonResult> result) {
        return result.failure();
    }

    @Test
    void theDefaultsBindWithNoSettings() {
        ArkProperties bound = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("flowcortex.llm.ark", ArkProperties.class);

        assertThat(bound.hasApiKey()).isFalse();
        assertThat(bound.baseUrl()).isEqualTo("https://ark.ap-southeast.bytepluses.com/api/v3");
        assertThat(bound.strictSchemaModels()).isEmpty();
        assertThat(new ArkModelPort(bound, timeout -> builder.build()).keyed()).isFalse();
    }

    @Test
    void settingsBindFromTheEnvironmentNames() {
        ArkProperties bound = new Binder(new MapConfigurationPropertySource(Map.of(
                "flowcortex.llm.ark.api-key", KEY,
                "flowcortex.llm.ark.base-url", "https://stub.test/v3/",
                "flowcortex.llm.ark.strict-schema-models", "seed-a, dola-b"))).bindOrCreate("flowcortex.llm.ark",
                        ArkProperties.class);

        assertThat(bound.hasApiKey()).isTrue();
        assertThat(bound.endpoint()).isEqualTo("https://stub.test/v3");
        assertThat(bound.strictSchema("dola-b")).isTrue();
        assertThat(bound.strictSchema("seed-c")).isFalse();
        assertThat(bound.toString()).doesNotContain(KEY);
    }

    @Test
    void aSchemaBoundRequestOnAThinkingOffSlot() {
        arkAnswers(HttpStatus.OK, ANSWER);
        String schema = "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"integer\"}}}";

        port(KEY, MODEL).sendJson(attempt("I", "T", schema, 0.2, "off"));

        JsonNode body = sentBody();
        assertThat(body.path("model").asString()).isEqualTo(MODEL);
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(body.path("messages").get(0).path("content").asString()).isEqualTo("I");
        assertThat(body.path("messages").get(1).path("role").asString()).isEqualTo("user");
        assertThat(body.path("messages").get(1).path("content").asString()).isEqualTo("T");
        JsonNode format = body.path("response_format");
        assertThat(format.path("type").asString()).isEqualTo("json_schema");
        assertThat(format.path("json_schema").path("name").asString()).isEqualTo("response");
        assertThat(format.path("json_schema").path("strict").asBoolean()).isTrue();
        assertThat(format.path("json_schema").path("schema")).isEqualTo(JSON.readTree(schema));
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.2);
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(16384);
        assertThat(body.path("thinking").path("type").asString()).isEqualTo("disabled");
        server.verify();
    }

    @Test
    void aGeminiTypedSchemaIsSentAsJsonSchemaNotStrict() {
        arkAnswers(HttpStatus.OK, ANSWER);
        String schema = """
                {"type":"OBJECT","propertyOrdering":["answered","answer"],"properties":{
                 "answered":{"type":"BOOLEAN"},"answer":{"type":"STRING","nullable":true},
                 "citedSlugs":{"type":"ARRAY","items":{"type":"STRING"}}},
                 "required":["answered","answer","citedSlugs"]}""";

        port(KEY).sendJson(attempt(null, "T", schema, null, null));

        JsonNode sent = sentBody().path("response_format").path("json_schema");
        assertThat(sent.path("strict").asBoolean(true)).isFalse();
        assertThat(sent.path("schema")).isEqualTo(JSON.readTree("""
                {"type":"object","properties":{"answered":{"type":"boolean"},
                 "answer":{"type":["string","null"]},
                 "citedSlugs":{"type":"array","items":{"type":"string"}}},
                 "required":["answered","answer","citedSlugs"]}"""));
    }

    @Test
    void theSchemaConversionLeavesNamesAndEnumValuesAlone() {
        arkAnswers(HttpStatus.OK, ANSWER);
        String schema = """
                {"type":"OBJECT","properties":{
                 "type":{"type":"STRING","enum":["STRING","OBJECT"]},
                 "format":{"type":"STRING","format":"enum"},
                 "when":{"type":"STRING","format":"date-time"},
                 "n":{"type":"INTEGER","format":"int32"},
                 "pick":{"anyOf":[{"type":"STRING","nullable":true},{"type":"NUMBER","nullable":false}]}}}""";

        port(KEY).sendJson(attempt(null, "T", schema, null, null));

        assertThat(sentBody().path("response_format").path("json_schema").path("schema"))
                .isEqualTo(JSON.readTree("""
                        {"type":"object","properties":{
                         "type":{"type":"string","enum":["STRING","OBJECT"]},
                         "format":{"type":"string"},
                         "when":{"type":"string","format":"date-time"},
                         "n":{"type":"integer"},
                         "pick":{"anyOf":[{"type":["string","null"]},{"type":"number"}]}}}"""));
    }

    @Test
    void noSchemaAndDefaultThinkingSendsJsonObjectOnly() {
        arkAnswers(HttpStatus.OK, ANSWER);

        port(KEY).sendJson(attempt(null, "T", null, null, null));

        JsonNode body = sentBody();
        assertThat(body.path("messages")).hasSize(1);
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("user");
        assertThat(body.path("response_format").path("type").asString()).isEqualTo("json_object");
        assertThat(body.has("thinking")).isFalse();
        assertThat(body.has("temperature")).isFalse();
    }

    @Test
    void anInlineVideoIsADataUriPartWithItsFps() {
        arkAnswers(HttpStatus.OK, ANSWER);
        byte[] bytes = "mp4-bytes".getBytes(StandardCharsets.UTF_8);

        port(KEY).sendJson(attempt(null, "T", null, null, null), new ArkModelPort.Video.Inline(bytes, "video/mp4", 1));

        JsonNode content = sentBody().path("messages").get(0).path("content");
        assertThat(content.get(0).path("type").asString()).isEqualTo("text");
        assertThat(content.get(0).path("text").asString()).isEqualTo("T");
        assertThat(content.get(1).path("type").asString()).isEqualTo("video_url");
        assertThat(content.get(1).path("video_url").path("url").asString())
                .isEqualTo("data:video/mp4;base64," + Base64.getEncoder().encodeToString(bytes));
        assertThat(content.get(1).path("video_url").path("fps").asDouble()).isEqualTo(1.0);
    }

    @Test
    void aFileIdVideoPartNamesTheFile() {
        arkAnswers(HttpStatus.OK, ANSWER);

        port(KEY).sendJson(attempt(null, "T", null, null, null), new ArkModelPort.Video.Uploaded("file-1", 2));

        JsonNode part = sentBody().path("messages").get(0).path("content").get(1);
        assertThat(part.path("type").asString()).isEqualTo("video_url");
        assertThat(part.path("video_url").path("file_id").asString()).isEqualTo("file-1");
        assertThat(part.path("video_url").has("url")).isFalse();
        assertThat(part.path("video_url").path("fps").asDouble()).isEqualTo(2.0);
    }

    @Test
    void answerIsReadWithModelAndTokens() {
        arkAnswers(HttpStatus.OK, ANSWER);

        AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt(null, "T", null, null, null));

        assertThat(result.result()).isEqualTo(new LlmJsonResult.Answered("{\"a\":1}", MODEL, 120, 30));
        assertThat(result.failure()).isNull();
        assertThat(result.outcome()).isEqualTo("answered");
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.detail()).contains("input_tokens=120").contains("output_tokens=30");
    }

    @Test
    void contentFilterIsBlocked() {
        arkAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"content_filter","message":{"role":"assistant","content":"x"}}],
                 "usage":{"prompt_tokens":5,"completion_tokens":0}}""");

        AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt(null, "T", null, null, null));

        assertThat(result.result()).isEqualTo(new LlmJsonResult.Blocked("content_filter"));
        assertThat(result.failure()).isNull();
        assertThat(result.outcome()).isEqualTo("blocked");
    }

    @Test
    void sensitiveContentErrorIsBlocked() {
        arkAnswers(HttpStatus.BAD_REQUEST, """
                {"error":{"code":"InputTextSensitiveContentDetected","message":"the prompt text is quoted here"}}""");

        AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt(null, "T", null, null, null));

        assertThat(result.result()).isEqualTo(new LlmJsonResult.Blocked("InputTextSensitiveContentDetected"));
        assertThat(result.failure()).isNull();
        assertThat(result.outcome()).isEqualTo("blocked");
        assertThat(result.status()).isEqualTo(400);
        assertThat(result.detail()).doesNotContain("quoted");
    }

    @Test
    void lengthIsUnusable() {
        arkAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"length","message":{"role":"assistant","content":"{\\"a\\":"}}],
                 "usage":{"prompt_tokens":5,"completion_tokens":16384}}""");

        AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt(null, "T", null, null, null));

        assertThat(failureOf(result)).isEqualTo(Kind.UNUSABLE);
        assertThat(result.outcome()).isEqualTo("unusable");
        assertThat(result.detail()).contains("finish_reason=length");
    }

    @Test
    void aStopAnswerThatIsNotJsonOrHasNoContentIsUnusable() {
        arkAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"sorry, no"}}]}""");
        arkAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":null}}]}""");
        arkAnswers(HttpStatus.OK, "{\"choices\":[]}");

        for (int i = 0; i < 3; i++) {
            AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt(null, "T", null, null, null));
            assertThat(failureOf(result)).isEqualTo(Kind.UNUSABLE);
        }
    }

    @Test
    void textThatIsNotJsonIsHandedBackForRepairWithItsTokensAndWhetherItEndedNormally() {
        arkAnswers(HttpStatus.OK, """
                {"model":"served-1","choices":[{"finish_reason":"stop","message":{"content":"```json {} ```"}}],
                 "usage":{"prompt_tokens":7,"completion_tokens":3}}""");
        arkAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"length","message":{"content":"{\\"a\\":"}}]}""");

        AttemptResult<LlmJsonResult> stopped = port(KEY).sendJson(attempt(null, "T", null, null, null));
        AttemptResult<LlmJsonResult> cut = port(KEY).sendJson(attempt(null, "T", null, null, null));

        assertThat(stopped.failure()).isEqualTo(Kind.UNUSABLE);
        assertThat(stopped.unparsed()).isEqualTo(new AttemptResult.Unparsed("```json {} ```", true, "served-1", 7, 3));
        assertThat(cut.unparsed().endedNormally()).isFalse();
    }

    @Test
    void statusesMapLikeGemini() {
        arkAnswers(HttpStatus.TOO_MANY_REQUESTS, "{\"error\":{\"code\":\"RequestLimitExceeded\"}}");
        arkAnswers(HttpStatus.SERVICE_UNAVAILABLE, "{}");
        arkAnswers(HttpStatus.NOT_FOUND, "{\"error\":{\"code\":\"ModelNotOpen\",\"message\":\"m\"}}");
        arkAnswers(HttpStatus.BAD_REQUEST, "{\"error\":{\"code\":\"InvalidParameter\"}}");
        arkAnswers(HttpStatus.OK, "this is not json");

        ArkModelPort port = port(KEY);
        AttemptResult<LlmJsonResult> quota = port.sendJson(attempt(null, "T", null, null, null));
        AttemptResult<LlmJsonResult> upstream = port.sendJson(attempt(null, "T", null, null, null));
        AttemptResult<LlmJsonResult> notOpen = port.sendJson(attempt(null, "T", null, null, null));
        AttemptResult<LlmJsonResult> badRequest = port.sendJson(attempt(null, "T", null, null, null));
        AttemptResult<LlmJsonResult> unreadable = port.sendJson(attempt(null, "T", null, null, null));

        assertThat(failureOf(quota)).isEqualTo(Kind.QUOTA_EXCEEDED);
        assertThat(quota.outcome()).isEqualTo("quota_exceeded");
        assertThat(failureOf(upstream)).isEqualTo(Kind.UPSTREAM);
        assertThat(upstream.status()).isEqualTo(503);
        assertThat(failureOf(notOpen)).isEqualTo(Kind.REJECTED);
        assertThat(notOpen.status()).isEqualTo(404);
        assertThat(notOpen.outcome()).isEqualTo("config_error");
        assertThat(failureOf(badRequest)).isEqualTo(Kind.REJECTED);
        assertThat(badRequest.status()).isEqualTo(400);
        assertThat(failureOf(unreadable)).isEqualTo(Kind.UPSTREAM);
        assertThat(unreadable.result()).isNull();
    }

    @Test
    void transportFailuresAreTimeoutAndUnreachable() {
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("read timed out " + KEY)));
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("refused " + KEY)));

        ArkModelPort port = port(KEY);
        AttemptResult<LlmJsonResult> timedOut = port.sendJson(attempt(null, "T", null, null, null));
        AttemptResult<LlmJsonResult> unreachable = port.sendJson(attempt(null, "T", null, null, null));

        assertThat(failureOf(timedOut)).isEqualTo(Kind.TIMEOUT);
        assertThat(timedOut.interrupted()).isFalse();
        assertThat(failureOf(unreachable)).isEqualTo(Kind.UNREACHABLE);
        assertThat(timedOut.detail() + unreachable.detail()).doesNotContain(KEY).doesNotContain("refused");
    }

    @Test
    void anInterruptedCallerIsReported() {
        server.expect(requestTo(URL)).andRespond(withException(new java.io.InterruptedIOException("x")));

        Thread.currentThread().interrupt();
        AttemptResult<LlmJsonResult> result;
        try {
            result = port(KEY).sendJson(attempt(null, "T", null, null, null));
        } finally {
            Thread.interrupted();
        }

        assertThat(result.interrupted()).isTrue();
        assertThat(result.outcome()).isEqualTo("interrupted");
    }

    @Test
    void speechIsUnsupported() {
        AttemptResult<?> result = port(KEY).sendSpeech("s", MODEL, "hello", "Kore");

        assertThat(result.failure()).isEqualTo(Kind.REJECTED);
        assertThat(result.result()).isNull();
        server.verify();
    }

    @Test
    void theKeyAppearsOnlyInTheAuthorizationHeader() {
        arkAnswers(HttpStatus.OK, ANSWER);

        AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt("I", "T", null, null, null));

        assertThat(requestUri.get()).doesNotContain(KEY);
        assertThat(requestBody.get()).doesNotContain(KEY);
        assertThat(result.detail()).doesNotContain(KEY);
        server.verify();
    }

    @Test
    void anOkBodyIsAcceptedWhateverTheContentType() {
        server.expect(requestTo(URL)).andRespond(withSuccess(ANSWER, MediaType.TEXT_PLAIN));

        AttemptResult<LlmJsonResult> result = port(KEY).sendJson(attempt(null, "T", null, null, null));

        assertThat(result.result()).isInstanceOf(LlmJsonResult.Answered.class);
    }
}

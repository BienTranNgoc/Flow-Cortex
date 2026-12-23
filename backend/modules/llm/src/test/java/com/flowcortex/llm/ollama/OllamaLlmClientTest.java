package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class OllamaLlmClientTest {

    private static final String BASE = "http://ollama.test/v1";
    private static final String URL = BASE + "/chat/completions";
    private static final String MODEL = "ollama/qwen2.5:3b";
    private static final String PROMPT = "secret-prompt";
    private static final String SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"a\":{\"type\":\"STRING\"}}}";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEXT_ANSWER = """
            {"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"Xin chào"}}],
             "model":"qwen2.5:3b","usage":{"prompt_tokens":120,"completion_tokens":40}}
            """;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AtomicReference<MockClientHttpRequest> sent = new AtomicReference<>();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private OllamaLlmClient client(String baseUrl) {
        return new OllamaLlmClient(new OllamaProperties(baseUrl), builder.build(), meters);
    }

    private static LlmTextRequest text(String system) {
        return new LlmTextRequest(MODEL, system, PROMPT, 0.4, 300);
    }

    private void ollamaAnswers(HttpStatus status, String body) {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(request -> sent.set((MockClientHttpRequest) request))
                .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private JsonNode sentBody() {
        return JSON.readTree(sent.get().getBodyAsString());
    }

    @Test
    void textModeSendsTheBareTagOneUserMessageAndNoResponseFormatOrAuth() {
        ollamaAnswers(HttpStatus.OK, TEXT_ANSWER);

        client(BASE).generateText(text(null));

        JsonNode body = sentBody();
        assertThat(body.path("model").asString()).isEqualTo("qwen2.5:3b");
        assertThat(body.path("messages")).hasSize(1);
        assertThat(body.path("messages").path(0).path("role").asString()).isEqualTo("user");
        assertThat(body.path("messages").path(0).path("content").asString()).isEqualTo(PROMPT);
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.4);
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(300);
        assertThat(body.path("reasoning_effort").asString()).isEqualTo("none");
        assertThat(body.has("response_format")).isFalse();
        assertThat(sent.get().getHeaders().containsHeader("Authorization")).isFalse();
        assertThat(sent.get().getURI().toString()).isEqualTo(URL);
    }

    @Test
    void aPromptThatMayNotFitTheWindowIsRejectedWithoutARequest() {
        LlmTextRequest request = new LlmTextRequest(MODEL, null, "1".repeat(16_384), 0.4, 300);

        assertThat(client(BASE).generateText(request)).isEqualTo(new LlmTextResult.Failed(Kind.REJECTED));
        assertThat(sent.get()).isNull();
    }

    @Test
    void aBlankSystemInstructionIsOmittedAndARealOneComesFirst() {
        ollamaAnswers(HttpStatus.OK, TEXT_ANSWER);
        ollamaAnswers(HttpStatus.OK, TEXT_ANSWER);

        client(BASE).generateText(text("  "));
        assertThat(sentBody().path("messages")).hasSize(1);
        client(BASE).generateText(text("Be brief."));

        assertThat(sentBody().path("messages")).hasSize(2);
        assertThat(sentBody().path("messages").path(0).path("role").asString()).isEqualTo("system");
        assertThat(sentBody().path("messages").path(1).path("role").asString()).isEqualTo("user");
    }

    @Test
    void jsonModeSendsTheSystemMessageFirstAndAJsonSchemaResponseFormat() {
        ollamaAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"stop","message":{"content":"{\\"a\\":\\"x\\"}"}}],
                 "usage":{"prompt_tokens":5,"completion_tokens":3}}
                """);

        LlmJsonResult result = client(BASE)
                .generateJson(new LlmJsonRequest(MODEL, "Be brief.", PROMPT, SCHEMA, 0.2, 256));

        JsonNode body = sentBody();
        assertThat(body.path("messages").path(0).path("role").asString()).isEqualTo("system");
        assertThat(body.path("messages").path(1).path("role").asString()).isEqualTo("user");
        assertThat(body.path("reasoning_effort").asString()).isEqualTo("none");
        assertThat(body.path("response_format").path("type").asString()).isEqualTo("json_schema");
        assertThat(body.path("response_format").path("json_schema").path("schema").path("type").asString())
                .isEqualTo("object");
        assertThat(result).isEqualTo(new LlmJsonResult.Answered("{\"a\":\"x\"}", MODEL, 5, 3));
    }

    @Test
    void aNormalTextAnswerCarriesTheTextTheUsageAndTheCatalogKey(CapturedOutput output) {
        ollamaAnswers(HttpStatus.OK, TEXT_ANSWER);

        LlmTextResult result = client(BASE).generateText(text(null));

        assertThat(result).isEqualTo(new LlmTextResult.Answered("Xin chào", MODEL, 120, 40));
        assertThat(output).contains("llm.request outcome=answered").doesNotContain(PROMPT)
                .doesNotContain("ollama.test").doesNotContain("Xin chào");
        server.verify();
    }

    @Test
    void aTruncatedAnswerIsUnusable() {
        ollamaAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"length","message":{"content":"cut"}}],
                 "usage":{"prompt_tokens":1,"completion_tokens":300}}
                """);

        assertThat(client(BASE).generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.UNUSABLE));
    }

    @Test
    void jsonModeWithNonJsonContentIsUnusable() {
        ollamaAnswers(HttpStatus.OK, """
                {"choices":[{"finish_reason":"stop","message":{"content":"not json at all"}}],
                 "usage":{"prompt_tokens":1,"completion_tokens":3}}
                """);

        assertThat(client(BASE).generateJson(new LlmJsonRequest(MODEL, null, PROMPT, SCHEMA, 0.2, 256)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
    }

    @Test
    void statusesMapLikeThePort() {
        ollamaAnswers(HttpStatus.NOT_FOUND, "{\"error\":{\"message\":\"model not found\"}}");
        ollamaAnswers(HttpStatus.BAD_REQUEST, "{}");
        ollamaAnswers(HttpStatus.TOO_MANY_REQUESTS, "{}");
        ollamaAnswers(HttpStatus.INTERNAL_SERVER_ERROR, "{}");
        ollamaAnswers(HttpStatus.OK, "this is not json");

        OllamaLlmClient client = client(BASE);

        assertThat(client.generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.REJECTED));
        assertThat(client.generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.REJECTED));
        assertThat(client.generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.QUOTA_EXCEEDED));
        assertThat(client.generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.UPSTREAM));
        assertThat(client.generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.UPSTREAM));
    }

    @Test
    void transportFailuresAreUnreachableAndTimeoutAndLeakNothing(CapturedOutput output) {
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("refused ollama.test")));
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("read timed out")));
        OllamaLlmClient client = client(BASE);

        assertThat(client.generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.UNREACHABLE));
        assertThat(client.generateJson(new LlmJsonRequest(MODEL, null, PROMPT, SCHEMA, 0.2, 256)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        assertThat(output).doesNotContain(PROMPT).doesNotContain("ollama.test").doesNotContain("refused");
    }

    @Test
    void theCreatedClientGivesUpAfterTheConfiguredTextTimeout() throws Exception {
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slow.createContext("/", exchange -> {
            try {
                Thread.sleep(3000);
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException | IOException ex) {
                // the caller gave up first: nothing to answer
            } finally {
                exchange.close();
            }
        });
        slow.start();
        try {
            OllamaProperties properties = new OllamaProperties(
                    "http://127.0.0.1:" + slow.getAddress().getPort() + "/v1", Duration.ofMillis(300));
            OllamaLlmClient created = OllamaLlmClient.create(properties, HttpClient.newHttpClient(), meters,
                    ObservationRegistry.NOOP);

            long started = System.nanoTime();
            LlmTextResult result = created.generateText(text(null));

            assertThat(result).isEqualTo(new LlmTextResult.Failed(Kind.TIMEOUT));
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        } finally {
            slow.stop(0);
        }
    }

    @Test
    void aBlankBaseUrlFailsAsRejectedWithoutARequest() {
        assertThat(client("").generateText(text(null))).isEqualTo(new LlmTextResult.Failed(Kind.REJECTED));
        assertThat(client(" ").generateJson(new LlmJsonRequest(MODEL, null, PROMPT, SCHEMA, 0.2, 256)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        server.verify();
    }
}

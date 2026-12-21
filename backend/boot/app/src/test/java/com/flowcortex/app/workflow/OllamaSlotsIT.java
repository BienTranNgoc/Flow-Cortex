package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Dubbing on with {@code GEMINI_API_KEY} empty and only an Ollama base URL set: the real slot gateway answers
 * a {@code translate} step from an Ollama stand-in, nothing reaches Gemini, and {@code tts} (Gemini-only
 * speech) stays unavailable.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.dub.enabled=true",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.llm.gemini.slots.dub-translate.models=ollama/test-tag,gemini-3.5-flash",
        "flowcortex.llm.gemini.slots.dub-translate.attempts=1",
        "flowcortex.llm.gemini.slots.dub-translate.retry-waits="})
@AutoConfigureTestRestTemplate
class OllamaSlotsIT extends AbstractWorkflowHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TRANSCRIPT =
            "{\"segments\":[{\"index\":1,\"startMs\":500,\"endMs\":3100,\"zh\":\"你好朋友们\"}]}";
    private static final String OLLAMA_ANSWER = "{\"model\":\"test-tag\",\"choices\":[{\"finish_reason\":\"stop\","
            + "\"message\":{\"role\":\"assistant\",\"content\":"
            + "\"[{\\\"index\\\":1,\\\"vi\\\":\\\"Xin chào các bạn\\\"}]\"}}],"
            + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}";

    private static final Stub OLLAMA = Stub.start(OLLAMA_ANSWER);
    /** Any request reaching it fails the test: with no Gemini key no Gemini model may be called. */
    private static final Stub GEMINI = Stub.start("{}");

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) {
        registry.add("flowcortex.llm.ollama.base-url", () -> OLLAMA.baseUrl() + "/v1");
        registry.add("flowcortex.llm.gemini.base-url", () -> GEMINI.baseUrl() + "/v1beta");
    }

    @AfterAll
    static void stopStubs() {
        OLLAMA.stop();
        GEMINI.stop();
    }

    @Autowired
    private JdbcTemplate jdbc;

    record WorkflowAvailabilityView(UUID id, boolean available) {
    }

    @Test
    void translateIsAnsweredByOllamaWithTheBareTagAndASchemaAndNothingReachesGemini() throws Exception {
        UserView user = newUser("ollama-translate");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("transcript", "echo", null),
                new NewWorkflowStep("translate", "translate", null));
        String token = loginAs(user);

        assertThat(get("/api/v1/workflows/" + workflow.id(), token, WorkflowAvailabilityView.class).getBody()
                .available()).isTrue();
        ResponseEntity<RunResponseView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRunRequestView(TRANSCRIPT), RunResponseView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT status FROM workflow_run WHERE id = ?", String.class, runId)).isEqualTo("completed"));

        assertThat(jdbc.queryForObject("SELECT output FROM run_step WHERE run_id = ? AND step_order = 2",
                String.class, runId)).contains("\"vi\":\"Xin chào các bạn\"");
        assertThat(OLLAMA.requests()).isNotEmpty().allSatisfy(request -> {
            assertThat(request.path()).isEqualTo("/v1/chat/completions");
            assertThat(request.authorization()).isNull();
            JsonNode body = JSON.readTree(request.body());
            assertThat(body.path("model").asString()).isEqualTo("test-tag");
            assertThat(body.path("response_format").path("type").asString()).isEqualTo("json_schema");
            assertThat(body.has("thinking")).isFalse();
        });
        assertThat(GEMINI.requests()).isEmpty();
    }

    @Test
    void ttsIsNotAvailableWithOnlyOllamaAndARunStartIsRefusedDubDisabled() {
        UserView user = newUser("ollama-tts");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("transcript", "echo", null),
                new NewWorkflowStep("translate", "translate", null), new NewWorkflowStep("voice", "tts", null));
        String token = loginAs(user);

        assertThat(get("/api/v1/workflows/" + workflow.id(), token, WorkflowAvailabilityView.class).getBody()
                .available()).isFalse();
        ResponseEntity<String> response = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRunRequestView(TRANSCRIPT), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).contains("\"code\":\"dub_disabled\"");
        assertThat(GEMINI.requests()).isEmpty();
    }

    /** One request as a stand-in server saw it. */
    record Seen(String path, String authorization, String body) {
    }

    /** A local server that records each request and answers every one 200 with a fixed JSON body. */
    private static final class Stub {

        private final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();

        private Stub(HttpServer server) {
            this.server = server;
        }

        static Stub start(String answer) {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                Stub stub = new Stub(server);
                server.createContext("/", exchange -> stub.answer(exchange, answer));
                server.start();
                return stub;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void answer(HttpExchange exchange, String answer) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<Seen> requests() {
            return seen;
        }

        void stop() {
            server.stop(0);
        }
    }
}

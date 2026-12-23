package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.llm.OllamaTextSeed;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution.Resolved;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.llm.catalog.ModelCatalogService;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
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
 * An {@code llm.text} step pinned to the shipped {@code ollama/qwen2.5:3b} with {@code GEMINI_API_KEY} empty and
 * credits on: the real router sends the call to an Ollama stand-in over HTTP, nothing reaches Gemini, and the run
 * is free. The row ships disabled, so it is first absent from the builder's model choices and then enabled. The
 * default model's row ships enabled and serves an unpinned step, a standard pin and a cheap pin without a key.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class OllamaLlmTextIT extends AbstractWorkflowHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MODEL = OllamaTextSeed.MODEL_KEY;
    private static final String ANSWER = "{\"model\":\"qwen2.5:3b\",\"choices\":[{\"finish_reason\":\"stop\","
            + "\"message\":{\"role\":\"assistant\",\"content\":\"Xin chào\"}}],"
            + "\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":40}}";

    private static final Stub OLLAMA = Stub.start(ANSWER);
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

    @Autowired
    private ModelCatalogService catalog;

    @Autowired
    private ModelCatalog resolver;

    record StartRequest(String input) {
    }

    record StartedRunView(UUID id, String status) {
    }

    record StepCreditsView(UUID id, Long chargedCredits, Long estimatedCredits) {
    }

    record ChargedRunView(UUID id, String status, Long chargedCredits, List<StepCreditsView> steps) {
    }

    @BeforeEach
    void shippedRowsAndAFreshCatalog() {
        OllamaTextSeed.reseed(jdbc);
        jdbc.update("UPDATE capability_catalog SET enabled = true WHERE capability = 'llm.text'");
        catalog.switchCapability("llm.text", true);
    }

    /** The container is shared across IT classes: leave the row as it ships (disabled). */
    @AfterEach
    void shippedRowDisabledAgain() {
        jdbc.update("UPDATE model_catalog SET enabled = false WHERE capability = 'llm.text' AND model_key = ?",
                MODEL);
        catalog.switchCapability("llm.text", true);
    }

    private UserView memberWithBalance(String prefix, long balance) {
        UserView member = newUser(prefix);
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, member.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    private List<String> pinnableModels(String token) throws Exception {
        JsonNode entries = JSON.readTree(get("/api/v1/step-types", token, String.class).getBody());
        for (JsonNode entry : entries) {
            if ("llm.text".equals(entry.path("type").asString())) {
                return entry.path("pin").path("models").valueStream()
                        .map(model -> model.path("modelKey").asString()).toList();
            }
        }
        throw new AssertionError("llm.text is not a step type");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"standard", "cheap"})
    void withoutAnyKeyTheDefaultModelServesEveryTierAStepMayAskFor(String tier) {
        String model = OllamaTextSeed.DEFAULT_MODEL_KEY;

        assertThat(resolver.resolve(new ModelResolveRequest("llm.text", null, tier, model, true)))
                .isEqualTo(new Resolved("llm.text", model, "ollama", "text"));
    }

    @Test
    void theShippedRowIsNotOfferedUntilEnabledThenARunIsAnsweredByOllamaForFree() throws Exception {
        UserView member = memberWithBalance("ollama-text", 50);
        String token = loginAs(member);
        assertThat(pinnableModels(token)).doesNotContain(MODEL);

        jdbc.update("UPDATE model_catalog SET enabled = true WHERE capability = 'llm.text' AND model_key = ?", MODEL);
        catalog.switchCapability("llm.text", true);
        assertThat(pinnableModels(token)).contains(MODEL);

        WorkflowView workflow = newWorkflow(member.id(), false, new NewWorkflowStep("gen", "llm.text", null,
                "{\"prompt\":\"secret-prompt\",\"systemInstruction\":\"Be brief.\",\"model\":\"" + MODEL + "\"}"));
        ResponseEntity<StartedRunView> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRequest("ignored"), StartedRunView.class);

        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID runId = started.getBody().id();
        RunView finished = awaitTerminal(member.id(), runId);
        assertThat(finished.status()).isEqualTo("completed");

        JsonNode output = JSON.readTree(finished.steps().get(0).output());
        assertThat(output.path("text").asString()).isEqualTo("Xin chào");
        assertThat(output.path("model").asString()).isEqualTo(MODEL);
        assertThat(output.path("provider").asString()).isEqualTo("ollama");
        assertThat(output.path("usage").path("inputTokens").asInt()).isEqualTo(120);
        assertThat(OLLAMA.requests()).hasSize(1).allSatisfy(request -> {
            assertThat(request.path()).isEqualTo("/v1/chat/completions");
            assertThat(request.authorization()).isNull();
            JsonNode body = JSON.readTree(request.body());
            assertThat(body.path("model").asString()).isEqualTo("qwen2.5:3b");
            assertThat(body.path("messages").path(0).path("role").asString()).isEqualTo("system");
            assertThat(body.path("messages").path(1).path("content").asString()).isEqualTo("secret-prompt");
            assertThat(body.has("response_format")).isFalse();
        });
        assertThat(GEMINI.requests()).isEmpty();

        ChargedRunView run = get("/api/v1/runs/" + runId, token, ChargedRunView.class).getBody();
        assertThat(run.chargedCredits()).isZero();
        assertThat(run.steps()).extracting(StepCreditsView::estimatedCredits).containsExactly(0L);
        assertThat(run.steps()).extracting(StepCreditsView::chargedCredits).containsExactly(0L);
        assertThat(jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id())).isEqualTo(50);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE run_id = ?", Long.class, runId))
                .isZero();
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

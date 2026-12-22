package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.chat.turn.TurnRunner;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A member chat turn on {@code ollama/test-tag} with {@code GEMINI_API_KEY} empty: the real router sends the turn to
 * an Ollama stand-in over HTTP, the stand-in asks for a read-only tool in round 1 and answers in round 2, and
 * nothing reaches Gemini. It does not import {@link ChatTestConfig}: its provider stub would replace the client.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.chat.enabled=true",
        "flowcortex.chat.model=ollama/test-tag",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class OllamaChatIT extends AbstractPostgresBootTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/chat/conversations";
    private static final String CALL_ID = "call_it_1";

    private static final Stub OLLAMA = Stub.start();
    /** Any request reaching it fails the test: with no Gemini key no Gemini call may be made. */
    private static final Stub GEMINI = Stub.start();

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
    private TestRestTemplate restTemplate;

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TurnRunner runner;

    record LoginRequest(String email, String password) {
    }

    record TokenResponse(String accessToken) {
    }

    record SendRequest(String text, List<Object> attachments) {
    }

    record Msg(UUID id, int seq, String role, String kind, String body, String status) {
    }

    record Sent(Msg userMessage, UUID assistantMessageId) {
    }

    @Test
    void aTurnCallsAToolAndStreamsTheAnswerFromOllamaWithoutAGeminiKey() throws Exception {
        OLLAMA.seen().clear();
        jdbcTemplate.update("UPDATE chat_settings SET enabled = true, updated_by = NULL WHERE id = 1");
        UserView admin = userService.createInitialAdmin(email("ollama-chat-admin"), "password123", "Chat Admin");
        UserView member = userService.createUser(admin.id(), email("ollama-chat"), "password123", "Thành viên",
                "MEMBER");
        String token = restTemplate.postForEntity("/api/v1/auth/login",
                new LoginRequest(member.email(), "password123"), TokenResponse.class).getBody().accessToken();
        UUID conversation = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("INSERT INTO chat_conversation (id, owner_id, title, created_at, updated_at, "
                + "last_activity_at) VALUES (?, ?, ?, ?, ?, ?)", conversation, member.id(), "Thread", now, now, now);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "vi");

        ResponseEntity<Sent> response = restTemplate.exchange(BASE + "/" + conversation + "/messages",
                HttpMethod.POST, new HttpEntity<>(new SendRequest("Các lần chạy của tôi?", null), headers),
                Sent.class);

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        UUID assistant = response.getBody().assistantMessageId();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM chat_message WHERE id = ?", String.class, assistant)).isEqualTo("done"));
        await().atMost(Duration.ofSeconds(10)).until(runner::idle);
        assertThat(jdbcTemplate.queryForObject("SELECT body FROM chat_message WHERE id = ?", String.class,
                assistant)).isEqualTo("Xin chào bạn");

        List<Seen> requests = OLLAMA.seen();
        assertThat(requests).hasSize(2);
        assertThat(requests).allSatisfy(seen -> {
            assertThat(seen.path()).isEqualTo("/v1/chat/completions");
            assertThat(seen.authorization()).isNull();
        });
        JsonNode first = JSON.readTree(requests.get(0).body());
        assertThat(first.path("model").asString()).isEqualTo("test-tag");
        assertThat(first.path("stream").asBoolean()).isTrue();
        assertThat(first.path("tools").valueStream().map(tool -> tool.path("function").path("name").asString()))
                .contains("list_my_runs", "find_workflows");
        JsonNode second = JSON.readTree(requests.get(1).body()).path("messages");
        JsonNode assistantCall = second.valueStream().filter(message -> message.has("tool_calls")).findFirst()
                .orElseThrow();
        assertThat(assistantCall.path("role").asString()).isEqualTo("assistant");
        assertThat(assistantCall.path("tool_calls").path(0).path("id").asString()).isEqualTo(CALL_ID);
        assertThat(assistantCall.path("tool_calls").path(0).path("function").path("name").asString())
                .isEqualTo("list_my_runs");
        JsonNode toolMessage = second.valueStream().filter(message -> "tool".equals(message.path("role").asString()))
                .findFirst().orElseThrow();
        assertThat(toolMessage.path("tool_call_id").asString()).isEqualTo(CALL_ID);
        assertThat(toolMessage.path("content").asString()).isNotBlank().doesNotContain("\"error\"");
        assertThat(GEMINI.seen()).isEmpty();
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private record Seen(String path, String authorization, String body) {
    }

    /** Round 1 (no tool result in the history yet) asks for list_my_runs; round 2 answers with text and usage. */
    private static final class Stub {

        private final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();

        private Stub(HttpServer server) {
            this.server = server;
        }

        static Stub start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                Stub stub = new Stub(server);
                server.createContext("/", stub::answer);
                server.start();
                return stub;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void answer(HttpExchange exchange) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestURI().getPath(), exchange.getRequestHeaders().getFirst("Authorization"),
                    body));
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                if (body.contains("\"role\":\"tool\"")) {
                    event(out, "{\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Xin chào\"},"
                            + "\"finish_reason\":null}]}");
                    event(out, "{\"choices\":[{\"index\":0,\"delta\":{\"content\":\" bạn\"},"
                            + "\"finish_reason\":null}]}");
                    event(out, "{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}");
                    event(out, "{\"choices\":[],\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":8}}");
                } else {
                    event(out, "{\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"\","
                            + "\"tool_calls\":[{\"id\":\"" + CALL_ID + "\",\"index\":0,\"type\":\"function\","
                            + "\"function\":{\"name\":\"list_my_runs\",\"arguments\":\"{}\"}}]},"
                            + "\"finish_reason\":null}]}");
                    event(out, "{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}");
                }
                event(out, "[DONE]");
            }
        }

        private static void event(OutputStream out, String json) throws IOException {
            out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<Seen> seen() {
            return seen;
        }

        void stop() {
            server.stop(0);
        }
    }
}

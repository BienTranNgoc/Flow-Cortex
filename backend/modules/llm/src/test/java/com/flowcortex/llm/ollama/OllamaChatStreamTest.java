package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTool;
import com.flowcortex.llm.api.LlmTurn;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class OllamaChatStreamTest {

    private static final String MODEL = "ollama/qwen2.5:3b";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private final List<String> requestPaths = new CopyOnWriteArrayList<>();
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;
    private Handler handler;

    @FunctionalInterface
    private interface Handler {
        void handle(int call, OutputStream out) throws IOException, InterruptedException;
    }

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.createContext("/", this::serve);
        server.start();
    }

    @AfterEach
    void stopStub() {
        release.countDown();
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }

    private void serve(HttpExchange exchange) throws IOException {
        int call = requestBodies.size();
        requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        requestPaths.add(exchange.getRequestURI().toString());
        authHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            handler.handle(call, out);
        } catch (IOException | InterruptedException ex) {
            // The client closing the connection mid-stream is what the cancel tests provoke.
        }
    }

    private static void event(OutputStream out, String json) throws IOException {
        out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void done(OutputStream out) throws IOException {
        event(out, "[DONE]");
    }

    private static String textChunk(String text) {
        return "{\"choices\":[{\"index\":0,\"delta\":{\"content\":\"" + text + "\"},\"finish_reason\":null}]}";
    }

    private static String finishChunk(String reason) {
        return "{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}";
    }

    private static String usageChunk(int in, int out) {
        return "{\"choices\":[],\"usage\":{\"prompt_tokens\":" + in + ",\"completion_tokens\":" + out + "}}";
    }

    private static String callChunk(String id, String name, String args) {
        String escaped = args.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":["
                + "{\"id\":\"" + id + "\",\"index\":0,\"type\":\"function\",\"function\":{\"name\":\"" + name
                + "\",\"arguments\":\"" + escaped + "\"}}]},\"finish_reason\":null}]}";
    }

    private static String fragmentChunk(String id, String args) {
        String escaped = args.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{" + (id == null ? "" : "\"id\":\"" + id + "\",")
                + "\"index\":0,\"function\":{\"arguments\":\"" + escaped + "\"}}]},\"finish_reason\":null}]}";
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private OllamaChatClient client(String baseUrl, Duration textTimeout) {
        return new OllamaChatClient(new OllamaProperties(baseUrl, textTimeout),
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2))
                        .build(), meters);
    }

    private OllamaChatClient client() {
        return client(baseUrl(), Duration.ofSeconds(10));
    }

    private static final LlmTool FIND = new LlmTool("find_workflows", "Finds workflows.",
            "{\"type\":\"OBJECT\",\"properties\":{\"q\":{\"type\":\"STRING\",\"nullable\":true}},"
                    + "\"propertyOrdering\":[\"q\"],\"required\":[\"q\"]}");

    private static LlmChatRequest request(String system, String language, List<LlmTurn> turns, List<LlmTool> tools) {
        return new LlmChatRequest(MODEL, system, turns, tools, 0.4, 1024, language, 512);
    }

    private static LlmChatRequest request() {
        return request("You are Nodi.", "vi", List.of(new LlmTurn.User("Hello")), List.of());
    }

    private static LlmChatRequest toolRequest(List<LlmTurn> turns) {
        return request("You are Nodi.", "en", turns, List.of(FIND));
    }

    private static final class Recorder implements LlmChatListener {
        final List<String> texts = new CopyOnWriteArrayList<>();
        final List<List<String>> calls = new CopyOnWriteArrayList<>();
        final AtomicBoolean cancel = new AtomicBoolean();
        boolean cancelAfterFirstText;

        @Override
        public void onText(String chunk) {
            texts.add(chunk);
            if (cancelAfterFirstText) {
                cancel.set(true);
            }
        }

        @Override
        public void onToolCall(String name, String argsJson, String providerState) {
            calls.add(List.of(name, argsJson, String.valueOf(providerState)));
        }

        @Override
        public boolean cancelled() {
            return cancel.get();
        }
    }

    // ---- group 1: text ----

    @Test
    void theRequestIsOneSystemMessageAndTheOpenAiStreamingShapeWithoutThinkingOrAuthorization() throws Exception {
        handler = (call, out) -> {
            event(out, textChunk("ok"));
            event(out, finishChunk("stop"));
            done(out);
        };

        client().stream(request(), new Recorder());

        assertThat(requestPaths).containsExactly("/v1/chat/completions");
        assertThat(authHeaders).containsExactly("null");
        JsonNode body = JSON.readTree(requestBodies.get(0));
        assertThat(body.path("model").asString()).isEqualTo("qwen2.5:3b");
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(body.path("stream_options").path("include_usage").asBoolean()).isTrue();
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(1024);
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.4);
        assertThat(body.path("messages")).hasSize(2);
        assertThat(body.path("messages").path(0).path("role").asString()).isEqualTo("system");
        assertThat(body.path("messages").path(0).path("content").asString()).contains("You are Nodi.")
                .contains("Answer in Vietnamese.");
        assertThat(body.path("messages").path(1).path("role").asString()).isEqualTo("user");
        assertThat(body.path("messages").path(1).path("content").asString()).isEqualTo("Hello");
        assertThat(body.path("reasoning_effort").asString()).isEqualTo("none");
        assertThat(requestBodies.get(0).toLowerCase()).doesNotContain("think");
        assertThat(body.has("tools")).isFalse();
    }

    @Test
    void aHistoryThatDoesNotFitTheWindowGoesOutWithoutItsOldestTurns() throws Exception {
        handler = (call, out) -> {
            event(out, textChunk("ok"));
            event(out, finishChunk("stop"));
            done(out);
        };

        // Without the first turn the rest would fit, but it would start with an answer.
        LlmChatOutcome outcome = client().stream(request("You are Nodi.", "vi",
                List.of(new LlmTurn.User("1".repeat(9_000)), new LlmTurn.Model("2".repeat(9_000)),
                        new LlmTurn.User("Second"), new LlmTurn.Model("Answer"), new LlmTurn.User("Last")),
                List.of()), new Recorder());

        assertThat(outcome).isInstanceOf(LlmChatOutcome.Finished.class);
        assertThat(requestBodies).hasSize(1);
        JsonNode messages = JSON.readTree(requestBodies.get(0)).path("messages");
        assertThat(messages.valueStream().map(message -> message.path("role").asString()))
                .containsExactly("system", "user", "assistant", "user");
        assertThat(messages.path(0).path("content").asString()).contains("You are Nodi.");
        assertThat(messages.path(1).path("content").asString()).isEqualTo("Second");
        assertThat(messages.path(3).path("content").asString()).isEqualTo("Last");
    }

    @Test
    void aShortenedHistoryKeepsTheCallAndResultOfTheRunningRound() throws Exception {
        handler = (call, out) -> {
            event(out, textChunk("ok"));
            event(out, finishChunk("stop"));
            done(out);
        };

        client().stream(toolRequest(List.of(new LlmTurn.User("1".repeat(9_000)),
                new LlmTurn.FunctionCall("find_workflows", "{\"q\":\"old\"}", "call_old"),
                new LlmTurn.FunctionResult("find_workflows", "{\"workflows\":[]}"),
                new LlmTurn.Model("Nothing found."), new LlmTurn.User("Last"),
                new LlmTurn.FunctionCall("find_workflows", "{\"q\":\"new\"}", "call_new"),
                new LlmTurn.FunctionResult("find_workflows", "2".repeat(8_000)))), new Recorder());

        assertThat(requestBodies).hasSize(1);
        JsonNode messages = JSON.readTree(requestBodies.get(0)).path("messages");
        assertThat(messages.valueStream().map(message -> message.path("role").asString()))
                .containsExactly("system", "user", "assistant", "tool");
        assertThat(messages.path(1).path("content").asString()).isEqualTo("Last");
        assertThat(messages.path(2).path("tool_calls").path(0).path("id").asString()).isEqualTo("call_new");
        assertThat(messages.path(3).path("tool_call_id").asString()).isEqualTo("call_new");
    }

    @Test
    void aSingleMessageThatIsTooLongIsRejectedWithoutARequest() {
        LlmChatOutcome outcome = client().stream(request("You are Nodi.", "vi",
                List.of(new LlmTurn.User("Hi"), new LlmTurn.Model("Hey"), new LlmTurn.User("1".repeat(17_000))),
                List.of()), new Recorder());

        assertThat(outcome).isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.REJECTED));
        assertThat(requestBodies).isEmpty();
    }

    @Test
    void theAnswerCapLeavesRoomForTheHistory() throws Exception {
        handler = (call, out) -> {
            event(out, textChunk("ok"));
            event(out, finishChunk("stop"));
            done(out);
        };

        client().stream(new LlmChatRequest(MODEL, "s", List.of(new LlmTurn.User("Hello")), List.of(), 0.4, 8192, "vi",
                512), new Recorder());

        assertThat(JSON.readTree(requestBodies.get(0)).path("max_completion_tokens").asInt()).isEqualTo(4096);
    }

    @Test
    void withoutASystemPromptTheLanguageLineIsStillTheOnlySystemMessage() throws Exception {
        handler = (call, out) -> done(out);

        client().stream(request(null, "en", List.of(new LlmTurn.User("Hi"), new LlmTurn.Model("Hey"),
                new LlmTurn.User("Again")), List.of()), new Recorder());

        JsonNode messages = JSON.readTree(requestBodies.get(0)).path("messages");
        assertThat(messages).hasSize(4);
        assertThat(messages.path(0).path("role").asString()).isEqualTo("system");
        assertThat(messages.path(0).path("content").asString()).isEqualTo("Answer in English.");
        assertThat(messages.path(2).path("role").asString()).isEqualTo("assistant");
        assertThat(messages.path(2).path("content").asString()).isEqualTo("Hey");
    }

    @Test
    void textDeltasReachTheListenerInOrderAndTheUsageChunkSetsTheTokens() {
        handler = (call, out) -> {
            event(out, "{\"choices\":[{\"index\":0,\"delta\":{\"reasoning\":\"hmm\"},\"finish_reason\":null}]}");
            event(out, textChunk("Xin "));
            event(out, textChunk("chào"));
            event(out, textChunk(""));
            event(out, finishChunk("stop"));
            event(out, usageChunk(50, 10));
            done(out);
        };
        Recorder listener = new Recorder();

        LlmChatOutcome outcome = client().stream(request(), listener);

        assertThat(listener.texts).containsExactly("Xin ", "chào");
        assertThat(outcome).isEqualTo(new LlmChatOutcome.Finished(MODEL, 50, 10, List.of()));
        assertThat(meters.get("llm.requests").tag("outcome", "answered").timer().count()).isEqualTo(1);
    }

    @Test
    void aStreamWithoutUsageOrDoneStillFinishesWithZeroTokens() {
        handler = (call, out) -> {
            event(out, textChunk("hi"));
            event(out, finishChunk("stop"));
        };

        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Finished(MODEL, 0, 0, List.of()));
    }

    @Test
    void aTextStreamCutWithoutFinishReasonOrDoneFailsUpstream() {
        handler = (call, out) -> event(out, textChunk("Xin "));

        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
    }

    @Test
    void aToolCallStreamCutWithoutFinishReasonOrDoneFailsUpstream() {
        handler = (call, out) -> event(out, callChunk("call_1", "find_workflows", "{}"));

        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
    }

    @Test
    void anErrorEventFailsUpstreamEvenAfterAFinishReason() {
        handler = (call, out) -> {
            event(out, textChunk("Xin "));
            event(out, "{\"error\":{\"message\":\"model crashed\"}}");
            event(out, finishChunk("stop"));
            done(out);
        };

        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
    }

    @Test
    void anErrorEventAsTheFirstEventFailsUpstream() {
        handler = (call, out) -> event(out, "{\"error\":{\"message\":\"model crashed\"}}");

        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
    }

    @Test
    void lengthWithoutToolCallsIsTruncated() {
        handler = (call, out) -> {
            event(out, textChunk("cut"));
            event(out, finishChunk("length"));
            event(out, usageChunk(8, 1024));
            done(out);
        };
        Recorder listener = new Recorder();

        assertThat(client().stream(request(), listener)).isEqualTo(new LlmChatOutcome.Truncated(MODEL, 8, 1024));
        assertThat(listener.texts).containsExactly("cut");
    }

    @Test
    void cancellingBetweenChunksStopsReading() {
        handler = (call, out) -> {
            event(out, textChunk("one"));
            release.await(10, TimeUnit.SECONDS);
            event(out, textChunk("two"));
        };
        Recorder listener = new Recorder();
        listener.cancelAfterFirstText = true;

        LlmChatOutcome outcome = client().stream(request(), listener);

        assertThat(outcome).isEqualTo(new LlmChatOutcome.Cancelled());
        assertThat(listener.texts).containsExactly("one");
        assertThat(meters.get("llm.requests").tag("outcome", "cancelled").timer().count()).isEqualTo(1);
    }

    @Test
    void cancellingWhileAReadBlocksClosesTheConnection() throws Exception {
        AtomicBoolean serverSawClose = new AtomicBoolean();
        handler = (call, out) -> {
            event(out, textChunk("one"));
            try {
                while (true) {
                    out.write(":keep-alive\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(50);
                }
            } catch (IOException ex) {
                serverSawClose.set(true);
            }
        };
        Recorder listener = new Recorder();
        CompletableFuture<LlmChatOutcome> outcome = CompletableFuture
                .supplyAsync(() -> client().stream(request(), listener));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (listener.texts.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        listener.cancel.set(true);

        assertThat(outcome.get(8, TimeUnit.SECONDS)).isEqualTo(new LlmChatOutcome.Cancelled());
        long closeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!serverSawClose.get() && System.nanoTime() < closeDeadline) {
            Thread.sleep(20);
        }
        assertThat(serverSawClose).isTrue();
    }

    @Test
    void cancellingBeforeTheCallNeverContactsOllama() {
        handler = (call, out) -> done(out);
        Recorder listener = new Recorder();
        listener.cancel.set(true);

        assertThat(client().stream(request(), listener)).isEqualTo(new LlmChatOutcome.Cancelled());
        assertThat(requestBodies).isEmpty();
    }

    @Test
    void aSilentStreamPastTheTextTimeoutFailsAsTimeout() {
        handler = (call, out) -> {
            event(out, textChunk("one"));
            release.await(10, TimeUnit.SECONDS);
        };
        Recorder listener = new Recorder();
        long started = System.nanoTime();

        LlmChatOutcome outcome = client(baseUrl(), Duration.ofMillis(400)).stream(request(), listener);

        assertThat(outcome).isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.TIMEOUT));
        assertThat(listener.texts).containsExactly("one");
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(3000);
    }

    private void respondWithStatus(int status) {
        server.removeContext("/");
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            requestBodies.add("status");
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
    }

    @Test
    void httpStatusesMapToTheOllamaFailureKinds() {
        respondWithStatus(429);
        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED, 429));
        respondWithStatus(404);
        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.REJECTED, 404));
        respondWithStatus(400);
        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.REJECTED, 400));
        respondWithStatus(500);
        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM, 500));
    }

    @Test
    void aConnectionRefusedIsUnreachable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        assertThat(client("http://127.0.0.1:" + closedPort + "/v1", Duration.ofSeconds(2))
                .stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UNREACHABLE));
    }

    @Test
    void aMalformedDataChunkFailsUpstream() {
        handler = (call, out) -> {
            event(out, textChunk("ok"));
            event(out, "{not json");
        };

        assertThat(client().stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
    }

    @Test
    void aBlankBaseUrlIsRejectedWithoutARequest() {
        handler = (call, out) -> done(out);

        assertThat(client("  ", Duration.ofSeconds(1)).stream(request(), new Recorder()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.REJECTED));
        assertThat(requestBodies).isEmpty();
    }

    @Test
    void theLogCarriesNeitherThePromptNorTheArgumentsNorTheBaseUrl(CapturedOutput output) {
        handler = (call, out) -> {
            event(out, callChunk("call_1", "find_workflows", "{\"q\":\"secret-args\"}"));
            event(out, textChunk("secret-answer"));
            event(out, finishChunk("stop"));
            done(out);
        };

        client().stream(request("sys-secret", "en", List.of(new LlmTurn.User("secret-question")), List.of(FIND)),
                new Recorder());
        respondWithStatus(500);
        client().stream(request(), new Recorder());

        assertThat(output.getAll()).contains("llm.request");
        assertThat(output.getAll()).doesNotContain("secret-question").doesNotContain("secret-args")
                .doesNotContain("secret-answer").doesNotContain("sys-secret")
                .doesNotContain("127.0.0.1:" + server.getAddress().getPort());
    }

    // ---- group 2: tools ----

    @Test
    void toolsAreDeclaredAsJsonSchemaFunctionsWithoutGeminiOnlyKeys() throws Exception {
        handler = (call, out) -> done(out);

        client().stream(toolRequest(List.of(new LlmTurn.User("Find"))), new Recorder());

        JsonNode tools = JSON.readTree(requestBodies.get(0)).path("tools");
        assertThat(tools).hasSize(1);
        assertThat(tools.path(0).path("type").asString()).isEqualTo("function");
        JsonNode function = tools.path(0).path("function");
        assertThat(function.path("name").asString()).isEqualTo("find_workflows");
        assertThat(function.path("description").asString()).isEqualTo("Finds workflows.");
        assertThat(function.path("parameters").path("type").asString()).isEqualTo("object");
        // A Gemini "nullable" string becomes the JSON Schema union of string and null.
        assertThat(function.path("parameters").path("properties").path("q").path("type").toString())
                .isEqualTo("[\"string\",\"null\"]");
        String parameters = function.path("parameters").toString();
        assertThat(parameters).doesNotContain("nullable").doesNotContain("propertyOrdering");
    }

    private static List<LlmTurn> parallelHistory() {
        return List.of(new LlmTurn.User("Go"),
                new LlmTurn.FunctionCall("find_workflows", "{\"q\":\"a\"}", "call_a"),
                new LlmTurn.FunctionCall("run_status", "{}", null),
                new LlmTurn.FunctionResult("find_workflows", "{\"workflows\":[1]}"),
                new LlmTurn.FunctionResult("run_status", "{\"status\":\"ok\"}"));
    }

    @Test
    void consecutiveCallsBecomeOneAssistantMessageFollowedByToolMessagesWithMatchingIds() throws Exception {
        handler = (call, out) -> done(out);
        OllamaChatClient client = client();

        client.stream(toolRequest(parallelHistory()), new Recorder());
        client.stream(toolRequest(parallelHistory()), new Recorder());

        JsonNode messages = JSON.readTree(requestBodies.get(0)).path("messages");
        assertThat(messages).hasSize(5);
        JsonNode assistant = messages.path(2);
        assertThat(assistant.path("role").asString()).isEqualTo("assistant");
        assertThat(assistant.path("content").isNull()).isTrue();
        JsonNode calls = assistant.path("tool_calls");
        assertThat(calls).hasSize(2);
        assertThat(calls.path(0).path("id").asString()).isEqualTo("call_a");
        assertThat(calls.path(0).path("type").asString()).isEqualTo("function");
        assertThat(calls.path(0).path("function").path("name").asString()).isEqualTo("find_workflows");
        assertThat(calls.path(0).path("function").path("arguments").asString()).isEqualTo("{\"q\":\"a\"}");
        String generated = calls.path(1).path("id").asString();
        assertThat(generated).isNotBlank().isNotEqualTo("call_a");
        assertThat(calls.path(1).path("function").path("arguments").asString()).isEqualTo("{}");
        assertThat(messages.path(3).path("role").asString()).isEqualTo("tool");
        assertThat(messages.path(3).path("tool_call_id").asString()).isEqualTo("call_a");
        assertThat(messages.path(3).path("content").asString()).isEqualTo("{\"workflows\":[1]}");
        assertThat(messages.path(4).path("tool_call_id").asString()).isEqualTo(generated);
        assertThat(messages.path(4).path("content").asString()).isEqualTo("{\"status\":\"ok\"}");
        JsonNode second = JSON.readTree(requestBodies.get(1)).path("messages");
        assertThat(second.path(2).path("tool_calls").path(1).path("id").asString()).isEqualTo(generated);
    }

    @Test
    void theInterleavedHistoryTheToolRoundsBuildStaysPairedAndUniquelyIdentified() throws Exception {
        handler = (call, out) -> done(out);
        List<LlmTurn> turns = List.of(new LlmTurn.User("Go"),
                new LlmTurn.FunctionCall("find_workflows", "{}", null),
                new LlmTurn.FunctionResult("find_workflows", "{\"n\":1}"),
                new LlmTurn.FunctionCall("run_status", "{}", null),
                new LlmTurn.FunctionResult("run_status", "{\"n\":2}"));

        client().stream(toolRequest(turns), new Recorder());

        JsonNode messages = JSON.readTree(requestBodies.get(0)).path("messages");
        assertThat(messages).hasSize(6);
        String first = messages.path(2).path("tool_calls").path(0).path("id").asString();
        String second = messages.path(4).path("tool_calls").path(0).path("id").asString();
        assertThat(first).isNotBlank().isNotEqualTo(second);
        assertThat(messages.path(3).path("tool_call_id").asString()).isEqualTo(first);
        assertThat(messages.path(5).path("tool_call_id").asString()).isEqualTo(second);
    }

    @Test
    void aWholeToolCallEndedWithStopFinishesWithThatCall() {
        handler = (call, out) -> {
            event(out, callChunk("call_x", "find_workflows", "{\"q\":\"video\"}"));
            event(out, finishChunk("stop"));
            event(out, usageChunk(30, 5));
            done(out);
        };
        Recorder listener = new Recorder();

        LlmChatOutcome outcome = client().stream(toolRequest(List.of(new LlmTurn.User("Find"))), listener);

        assertThat(outcome).isEqualTo(new LlmChatOutcome.Finished(MODEL, 30, 5,
                List.of(new LlmChatOutcome.ToolCall("find_workflows", "{\"q\":\"video\"}", "call_x"))));
        assertThat(listener.calls).containsExactly(List.of("find_workflows", "{\"q\":\"video\"}", "call_x"));
    }

    @Test
    void aToolCallWinsOverALengthFinish() {
        handler = (call, out) -> {
            event(out, callChunk("call_x", "find_workflows", "{}"));
            event(out, finishChunk("length"));
            done(out);
        };

        LlmChatOutcome outcome = client().stream(toolRequest(List.of(new LlmTurn.User("Find"))), new Recorder());

        assertThat(outcome).isInstanceOf(LlmChatOutcome.Finished.class);
        assertThat(((LlmChatOutcome.Finished) outcome).toolCalls()).hasSize(1);
    }

    @Test
    void parallelCallsWithDifferentIdsAndTheSameIndexStayTwoCallsInOrder() {
        handler = (call, out) -> {
            event(out, callChunk("call_1", "find_workflows", "{\"q\":\"a\"}"));
            event(out, callChunk("call_2", "run_status", "{}"));
            event(out, finishChunk("stop"));
            done(out);
        };
        Recorder listener = new Recorder();

        LlmChatOutcome outcome = client().stream(toolRequest(List.of(new LlmTurn.User("Find"))), listener);

        assertThat(((LlmChatOutcome.Finished) outcome).toolCalls()).containsExactly(
                new LlmChatOutcome.ToolCall("find_workflows", "{\"q\":\"a\"}", "call_1"),
                new LlmChatOutcome.ToolCall("run_status", "{}", "call_2"));
        assertThat(listener.calls).hasSize(2);
    }

    @Test
    void argumentFragmentsAreAppendedToTheOpenCall() {
        handler = (call, out) -> {
            event(out, callChunk("call_f", "find_workflows", ""));
            event(out, fragmentChunk(null, "{\"q\":"));
            event(out, fragmentChunk("call_f", "\"vid"));
            event(out, fragmentChunk(null, "eo\"}"));
            event(out, finishChunk("tool_calls"));
            done(out);
        };

        LlmChatOutcome outcome = client().stream(toolRequest(List.of(new LlmTurn.User("Find"))), new Recorder());

        assertThat(((LlmChatOutcome.Finished) outcome).toolCalls())
                .containsExactly(new LlmChatOutcome.ToolCall("find_workflows", "{\"q\":\"video\"}", "call_f"));
    }

    @Test
    void blankArgumentsBecomeAnEmptyObjectAndAMissingIdIsNull() {
        handler = (call, out) -> {
            event(out, "{\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":"
                    + "{\"name\":\"run_status\",\"arguments\":\"\"}}]},\"finish_reason\":null}]}");
            event(out, finishChunk("stop"));
            done(out);
        };

        LlmChatOutcome outcome = client().stream(toolRequest(List.of(new LlmTurn.User("Find"))), new Recorder());

        assertThat(((LlmChatOutcome.Finished) outcome).toolCalls())
                .containsExactly(new LlmChatOutcome.ToolCall("run_status", "{}", null));
    }

    @Test
    void theCallIdOfRoundOneIsSentBackInRoundTwo() throws Exception {
        handler = (call, out) -> {
            if (call == 0) {
                event(out, callChunk("call_x", "find_workflows", "{\"q\":\"v\"}"));
                event(out, finishChunk("stop"));
            } else {
                event(out, textChunk("Here"));
                event(out, finishChunk("stop"));
            }
            done(out);
        };
        OllamaChatClient client = client();
        List<LlmTurn> turns = new java.util.ArrayList<>(List.of(new LlmTurn.User("Find")));

        LlmChatOutcome.ToolCall asked = ((LlmChatOutcome.Finished) client.stream(toolRequest(turns),
                new Recorder())).toolCalls().get(0);
        turns.add(new LlmTurn.FunctionCall(asked.name(), asked.argsJson(), asked.providerState()));
        turns.add(new LlmTurn.FunctionResult(asked.name(), "{\"workflows\":[]}"));
        LlmChatOutcome second = client.stream(toolRequest(turns), new Recorder());

        assertThat(second).isInstanceOf(LlmChatOutcome.Finished.class);
        JsonNode messages = JSON.readTree(requestBodies.get(1)).path("messages");
        assertThat(messages.path(2).path("tool_calls").path(0).path("id").asString()).isEqualTo("call_x");
        assertThat(messages.path(3).path("tool_call_id").asString()).isEqualTo("call_x");
    }
}

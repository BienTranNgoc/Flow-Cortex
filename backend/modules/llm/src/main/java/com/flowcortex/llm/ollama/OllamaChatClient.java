package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTool;
import com.flowcortex.llm.api.LlmTurn;
import com.flowcortex.llm.ark.ArkJsonSchema;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gateway.OutputTokenPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link LlmChatClient} over the OpenAI-compatible streaming {@code /chat/completions} of a local Ollama.
 * Uses the JDK client because closing its response stream aborts a read that is blocked in the socket,
 * which a cancelled chat needs. Logs one line per round with model, outcome, latency and token counts
 * only: never the prompt, the history, the answer, tool arguments, the provider's error body or the base URL.
 */
public final class OllamaChatClient implements LlmChatClient {

    private static final Logger LOG = LoggerFactory.getLogger(OllamaChatClient.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String DATA_PREFIX = "data:";

    private static final long WATCH_POLL_MILLIS = 100;

    private final OllamaProperties properties;

    private final HttpClient http;

    private final MeterRegistry meters;

    OllamaChatClient(OllamaProperties properties, HttpClient http, MeterRegistry meters) {
        this.properties = properties;
        this.http = http;
        this.meters = meters;
    }

    /** The client over the module's HTTP client; {@code textTimeout} is how long a stream may stay silent. */
    public static OllamaChatClient create(OllamaProperties properties, HttpClient http, MeterRegistry meters) {
        return new OllamaChatClient(properties, http, meters);
    }

    @Override
    public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
        String model = request.model();
        long started = System.nanoTime();
        if (listener.cancelled()) {
            return finish(model, "cancelled", started, new LlmChatOutcome.Cancelled());
        }
        if (!properties.hasBaseUrl()) {
            LOG.error("llm.request mode=stream outcome=config_error reason=missing_base_url model={}", model);
            return finish(model, "config_error", started, new LlmChatOutcome.Failed(Kind.REJECTED));
        }
        List<LlmTurn> turns = request.turns();
        ObjectNode body = body(request, turns);
        boolean fits = OllamaWindow.fits(body, properties.contextLength());
        int dropped = 0;
        // Older turns are left out up to the next member turn, so a call keeps its result and the last member turn
        // and all that follows it always stay.
        for (int start = 1; !fits && start < turns.size(); start++) {
            if (turns.get(start) instanceof LlmTurn.User) {
                body = body(request, turns.subList(start, turns.size()));
                fits = OllamaWindow.fits(body, properties.contextLength());
                dropped = start;
            }
        }
        if (!fits) {
            LOG.warn("llm.request mode=stream outcome={} model={}", OllamaModelPort.PROMPT_TOO_LONG, model);
            return finish(model, OllamaModelPort.PROMPT_TOO_LONG, started, new LlmChatOutcome.Failed(Kind.REJECTED));
        }
        if (dropped > 0) {
            LOG.info("llm.request mode=stream history_shortened dropped_turns={} model={}", dropped, model);
        }
        HttpRequest httpRequest;
        try {
            httpRequest = HttpRequest.newBuilder(URI.create(properties.endpoint() + "/chat/completions"))
                    .timeout(properties.textTimeout())
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)))
                    .build();
        } catch (IllegalArgumentException ex) {
            LOG.error("llm.request mode=stream outcome=config_error reason=invalid_base_url model={}", model);
            return finish(model, "config_error", started, new LlmChatOutcome.Failed(Kind.REJECTED));
        }
        Watch watch = new Watch(listener, properties.textTimeout());
        Thread watcher = Thread.ofVirtual().name("llm-chat-watch").start(watch);
        try {
            return exchange(model, httpRequest, listener, watch, started);
        } finally {
            watch.done = true;
            watcher.interrupt();
        }
    }

    private LlmChatOutcome exchange(String model, HttpRequest httpRequest, LlmChatListener listener, Watch watch,
            long started) {
        CompletableFuture<HttpResponse<InputStream>> pending = http.sendAsync(httpRequest,
                HttpResponse.BodyHandlers.ofInputStream());
        watch.pending = pending;
        HttpResponse<InputStream> response;
        try {
            response = pending.get();
        } catch (CancellationException ex) {
            return finish(model, "cancelled", started, new LlmChatOutcome.Cancelled());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return failed(model, Kind.UPSTREAM, started, ex);
        } catch (ExecutionException ex) {
            return ioFailure(model, ex.getCause() == null ? ex : ex.getCause(), watch, started);
        }
        try (InputStream in = response.body()) {
            Kind statusKind = OllamaModelPort.statusKind(response.statusCode());
            if (statusKind != null) {
                // The body is closed unread: it is never logged.
                LOG.warn("llm.request mode=stream outcome={} status={} model={} latency_ms={}",
                        OllamaModelPort.outcome(statusKind), response.statusCode(), model, millisSince(started));
                return finish(model, OllamaModelPort.outcome(statusKind), started,
                        new LlmChatOutcome.Failed(statusKind, response.statusCode()));
            }
            watch.touch();
            watch.body = in;
            Round round = new Round();
            return read(model, in, round, listener, watch, started)
                    .withUsage(LlmChatOutcome.Usage.counted(round.inputTokens, round.outputTokens));
        } catch (IOException ex) {
            return ioFailure(model, ex, watch, started);
        }
    }

    private LlmChatOutcome read(String model, InputStream in, Round round, LlmChatListener listener, Watch watch,
            long started) throws IOException {
        BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                watch.touch();
                if (line.startsWith(DATA_PREFIX) && !handle(line.substring(DATA_PREFIX.length()).strip(), round,
                        listener)) {
                    return failed(model, Kind.UPSTREAM, started, new IOException("malformed_event"));
                }
                if (round.done) {
                    break;
                }
                if (listener.cancelled()) {
                    return finish(model, "cancelled", started, new LlmChatOutcome.Cancelled());
                }
            }
        } catch (IOException ex) {
            return ioFailure(model, ex, watch, started);
        }
        return conclude(model, round, watch, listener, started);
    }

    private LlmChatOutcome conclude(String model, Round round, Watch watch, LlmChatListener listener, long started) {
        if (watch.cancelledByWatch || listener.cancelled()) {
            return finish(model, "cancelled", started, new LlmChatOutcome.Cancelled());
        }
        if (watch.idleExpired) {
            return failed(model, Kind.TIMEOUT, started, null);
        }
        if (round.errored || (round.finishReason == null && !round.done)) {
            // An error event or a stream cut before finish_reason/[DONE]: partial text is never a completed answer.
            return failed(model, Kind.UPSTREAM, started,
                    new IOException(round.errored ? "error_event" : "incomplete_stream"));
        }
        List<LlmChatOutcome.ToolCall> calls = round.toolCalls();
        if (calls.isEmpty() && "length".equals(round.finishReason)) {
            LOG.warn("llm.request mode=stream outcome=truncated model={} latency_ms={} input_tokens={} "
                    + "output_tokens={}", model, millisSince(started), round.inputTokens, round.outputTokens);
            return finish(model, "truncated", started,
                    new LlmChatOutcome.Truncated(model, round.inputTokens, round.outputTokens));
        }
        for (LlmChatOutcome.ToolCall call : calls) {
            listener.onToolCall(call.name(), call.argsJson(), call.providerState());
        }
        LOG.info("llm.request mode=stream outcome=answered model={} latency_ms={} input_tokens={} output_tokens={} "
                + "tool_calls={}", model, millisSince(started), round.inputTokens, round.outputTokens, calls.size());
        return finish(model, "answered", started,
                new LlmChatOutcome.Finished(model, round.inputTokens, round.outputTokens, calls));
    }

    /** Applies one event; false when the payload is not JSON. */
    private static boolean handle(String payload, Round round, LlmChatListener listener) {
        if (payload.isEmpty()) {
            return true;
        }
        if ("[DONE]".equals(payload)) {
            round.done = true;
            return true;
        }
        JsonNode event;
        try {
            event = JSON.readTree(payload);
        } catch (JacksonException ex) {
            return false;
        }
        if (event.has("error")) {
            round.errored = true;
            round.done = true;
            return true;
        }
        JsonNode usage = event.path("usage");
        if (usage.isObject()) {
            round.inputTokens = usage.path("prompt_tokens").asInt(round.inputTokens);
            round.outputTokens = usage.path("completion_tokens").asInt(round.outputTokens);
        }
        JsonNode choice = event.path("choices").path(0);
        JsonNode delta = choice.path("delta");
        if (delta.path("content").isString() && !delta.path("content").asString().isEmpty()) {
            listener.onText(delta.path("content").asString());
        }
        for (JsonNode call : delta.path("tool_calls")) {
            round.accumulate(call);
        }
        String finishReason = textOrNull(choice.path("finish_reason"));
        if (finishReason != null) {
            round.finishReason = finishReason;
        }
        return true;
    }

    private static ObjectNode body(LlmChatRequest request, List<LlmTurn> turns) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", ModelVendor.wireModel(request.model()));
        body.put("stream", true);
        body.putObject("stream_options").put("include_usage", true);
        body.put("temperature", request.temperature());
        // The answer shares the window with the history; nothing is lost of it to thinking, which is off.
        body.put("max_completion_tokens",
                Math.min(request.maxOutputTokens(), OutputTokenPolicy.jsonCap(request.model())));
        OllamaModelPort.withoutThinking(body);
        ArrayNode messages = body.putArray("messages");
        String language = "Answer in " + ("vi".equals(request.language()) ? "Vietnamese" : "English") + ".";
        String system = request.systemInstruction() == null || request.systemInstruction().isBlank() ? language
                : request.systemInstruction() + "\n\n" + language;
        messages.addObject().put("role", "system").put("content", system);
        addTurns(messages, turns);
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (LlmTool tool : request.tools()) {
                ObjectNode function = tools.addObject().put("type", "function").putObject("function")
                        .put("name", tool.name());
                if (tool.description() != null) {
                    function.put("description", tool.description());
                }
                function.set("parameters", parameters(tool.parametersSchemaJson()));
            }
        }
        return body;
    }

    /**
     * A run of consecutive calls is one assistant message, and the results that follow are matched to its
     * calls by position. The tool rounds append call and result as pairs, so their history is a series of
     * one-call messages, which the API accepts as well.
     */
    private static void addTurns(ArrayNode messages, List<LlmTurn> turns) {
        ArrayNode openCalls = null;
        List<String> ids = new ArrayList<>();
        int group = 0;
        int results = 0;
        for (LlmTurn turn : turns) {
            switch (turn) {
                case LlmTurn.User user -> {
                    messages.addObject().put("role", "user").put("content", user.text());
                    openCalls = null;
                }
                case LlmTurn.Model model -> {
                    messages.addObject().put("role", "assistant").put("content", model.text());
                    openCalls = null;
                }
                case LlmTurn.FunctionCall call -> {
                    if (openCalls == null) {
                        ObjectNode assistant = messages.addObject().put("role", "assistant");
                        assistant.putNull("content");
                        openCalls = assistant.putArray("tool_calls");
                        ids = new ArrayList<>();
                        group++;
                        results = 0;
                    }
                    String id = call.providerState() != null && !call.providerState().isBlank()
                            ? call.providerState() : generatedId(group, ids.size());
                    ids.add(id);
                    ObjectNode function = openCalls.addObject().put("id", id).put("type", "function")
                            .putObject("function").put("name", call.name());
                    function.put("arguments", call.argsJson() == null || call.argsJson().isBlank() ? "{}"
                            : call.argsJson());
                }
                case LlmTurn.FunctionResult result -> {
                    openCalls = null;
                    String id = results < ids.size() ? ids.get(results) : generatedId(group, results);
                    results++;
                    messages.addObject().put("role", "tool").put("tool_call_id", id).put("content",
                            result.resultJson());
                }
            }
        }
    }

    private static String generatedId(int group, int position) {
        return "call_" + group + "_" + position;
    }

    private static JsonNode parameters(String schemaJson) {
        if (schemaJson != null && !schemaJson.isBlank()) {
            try {
                return ArkJsonSchema.of(JSON.readTree(schemaJson));
            } catch (JacksonException ex) {
                // An unreadable schema is declared as no parameters rather than failing the whole turn.
            }
        }
        ObjectNode empty = JSON.createObjectNode().put("type", "object");
        empty.putObject("properties");
        return empty;
    }

    /** A failure raised by an abort the watcher made is the cancel or idle timeout, not an upstream fault. */
    private LlmChatOutcome ioFailure(String model, Throwable cause, Watch watch, long started) {
        if (watch.cancelledByWatch) {
            return finish(model, "cancelled", started, new LlmChatOutcome.Cancelled());
        }
        if (watch.idleExpired) {
            return failed(model, Kind.TIMEOUT, started, cause);
        }
        return failed(model, OllamaModelPort.ioKind(cause), started, cause);
    }

    private LlmChatOutcome failed(String model, Kind kind, long started, Throwable cause) {
        String outcome = OllamaModelPort.outcome(kind);
        LOG.warn("llm.request mode=stream outcome={} model={} latency_ms={} error={}", outcome, model,
                millisSince(started), cause == null ? "idle_timeout" : cause.getClass().getSimpleName());
        return finish(model, outcome, started, new LlmChatOutcome.Failed(kind));
    }

    private LlmChatOutcome finish(String model, String outcome, long started, LlmChatOutcome result) {
        Timer.builder("llm.requests")
                .description("Calls to the language model provider, by model and outcome")
                .tag("model", model)
                .tag("outcome", outcome)
                .register(meters)
                .record(millisSince(started), TimeUnit.MILLISECONDS);
        return result;
    }

    private static String textOrNull(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }

    private static long millisSince(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    /** One tool call being assembled from the stream. */
    private static final class PartialCall {
        private final String id;
        private String name;
        private final StringBuilder arguments = new StringBuilder();

        PartialCall(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /** What one round has produced so far. */
    private static final class Round {
        private int inputTokens;
        private int outputTokens;
        private String finishReason;
        private boolean done;
        private boolean errored;
        private final List<PartialCall> calls = new ArrayList<>();
        private final Map<String, PartialCall> byId = new HashMap<>();

        /**
         * Calls are told apart by id and arrival order, never by {@code index}: Ollama gives parallel calls
         * the same index. A fragment with neither id nor name continues the last call.
         */
        void accumulate(JsonNode call) {
            String id = textOrNull(call.path("id"));
            JsonNode function = call.path("function");
            String name = textOrNull(function.path("name"));
            PartialCall target;
            if (id != null && byId.containsKey(id)) {
                target = byId.get(id);
                if (target.name == null) {
                    target.name = name;
                }
            } else if (id != null || name != null) {
                target = new PartialCall(id, name);
                calls.add(target);
                if (id != null) {
                    byId.put(id, target);
                }
            } else if (!calls.isEmpty()) {
                target = calls.get(calls.size() - 1);
            } else {
                return;
            }
            JsonNode arguments = function.path("arguments");
            if (arguments.isString()) {
                target.arguments.append(arguments.asString());
            } else if (arguments.isObject()) {
                target.arguments.append(JSON.writeValueAsString(arguments));
            }
        }

        List<LlmChatOutcome.ToolCall> toolCalls() {
            List<LlmChatOutcome.ToolCall> result = new ArrayList<>();
            for (PartialCall call : calls) {
                if (call.name != null) {
                    String args = call.arguments.toString();
                    result.add(new LlmChatOutcome.ToolCall(call.name, args.isBlank() ? "{}" : args, call.id));
                }
            }
            return result;
        }
    }

    /**
     * Aborts the exchange when the listener cancels or no line arrives within the idle limit: closing the
     * response stream is what frees a read blocked in the socket. Same loop as the Gemini chat client's,
     * copied so that client stays untouched (shortcut: two copies, extract a shared helper when a third
     * streaming client appears).
     */
    private static final class Watch implements Runnable {

        private final LlmChatListener listener;

        private final long idleNanos;

        private volatile boolean done;

        private volatile boolean cancelledByWatch;

        private volatile boolean idleExpired;

        private volatile long lastActivity = System.nanoTime();

        private volatile CompletableFuture<?> pending;

        private volatile InputStream body;

        Watch(LlmChatListener listener, Duration idle) {
            this.listener = listener;
            this.idleNanos = idle.toNanos();
        }

        void touch() {
            lastActivity = System.nanoTime();
        }

        @Override
        public void run() {
            while (!done) {
                try {
                    Thread.sleep(WATCH_POLL_MILLIS);
                } catch (InterruptedException ex) {
                    return;
                }
                if (done) {
                    return;
                }
                if (listener.cancelled()) {
                    cancelledByWatch = true;
                    abort();
                } else if (body != null && System.nanoTime() - lastActivity > idleNanos) {
                    idleExpired = true;
                    abort();
                }
            }
        }

        private void abort() {
            CompletableFuture<?> future = pending;
            if (future != null) {
                future.cancel(true);
            }
            InputStream stream = body;
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ex) {
                    // Already closing: the reader sees the failure.
                }
            }
        }
    }
}

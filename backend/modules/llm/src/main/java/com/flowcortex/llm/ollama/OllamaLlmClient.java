package com.flowcortex.llm.ollama;

import static com.flowcortex.llm.ollama.OllamaModelPort.ioKind;
import static com.flowcortex.llm.ollama.OllamaModelPort.outcome;
import static com.flowcortex.llm.ollama.OllamaModelPort.parse;
import static com.flowcortex.llm.ollama.OllamaModelPort.statusKind;
import static com.flowcortex.llm.ollama.OllamaModelPort.text;
import static com.flowcortex.llm.ollama.OllamaModelPort.withoutThinking;

import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.ark.ArkJsonSchema;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gateway.SlotTelemetry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.net.http.HttpClient;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link LlmClient} over an Ollama server's OpenAI-compatible {@code /chat/completions}: exactly one request to
 * the named {@code ollama/} model, no retry, no fallback, no key. Every provider problem comes back as
 * {@code Failed(kind)}, classified as {@link OllamaModelPort} classifies it. Logs one line per call with the
 * model, outcome, latency and token counts only: never the prompt, the answer or the URL.
 */
public final class OllamaLlmClient implements LlmClient {

    static final String SLOT = "direct";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Raw(int status, byte[] body) {
    }

    /** What one call came to: a failure kind, or the content with its token counts. */
    private record Outcome(Kind failure, String content, int inputTokens, int outputTokens, String outcome,
            int status, String detail) {
    }

    private final OllamaProperties properties;

    private final RestClient restClient;

    private final SlotTelemetry telemetry;

    OllamaLlmClient(OllamaProperties properties, RestClient restClient, MeterRegistry meters) {
        this(properties, restClient, meters, ObservationRegistry.NOOP);
    }

    OllamaLlmClient(OllamaProperties properties, RestClient restClient, MeterRegistry meters,
            ObservationRegistry observations) {
        this.properties = properties;
        this.restClient = restClient;
        this.telemetry = new SlotTelemetry(meters, observations);
    }

    /** The client over the module's HTTP client, whose every call gives up after {@code textTimeout}. */
    public static OllamaLlmClient create(OllamaProperties properties, HttpClient http, MeterRegistry meters,
            ObservationRegistry observations) {
        return new OllamaLlmClient(properties, OllamaConfig.restClient(http, properties.textTimeout()), meters,
                observations);
    }

    @Override
    public LlmJsonResult generateJson(LlmJsonRequest request) {
        ObjectNode body = body(request.model(), request.systemInstruction(), request.userText(),
                request.temperature(), request.maxOutputTokens());
        if (request.responseSchemaJson() == null) {
            body.putObject("response_format").put("type", "json_object");
        } else {
            ObjectNode jsonSchema = body.putObject("response_format").put("type", "json_schema")
                    .putObject("json_schema").put("name", "response");
            jsonSchema.set("schema", ArkJsonSchema.of(schema(request.responseSchemaJson())));
        }
        Outcome out = call(request.model(), body, true);
        if (out.failure() != null) {
            return new LlmJsonResult.Failed(out.failure());
        }
        return new LlmJsonResult.Answered(out.content(), request.model(), out.inputTokens(), out.outputTokens());
    }

    @Override
    public LlmTextResult generateText(LlmTextRequest request) {
        ObjectNode body = body(request.model(), request.systemInstruction(), request.userText(),
                request.temperature(), request.maxOutputTokens());
        Outcome out = call(request.model(), body, false);
        if (out.failure() != null) {
            return new LlmTextResult.Failed(out.failure());
        }
        return new LlmTextResult.Answered(out.content(), request.model(), out.inputTokens(), out.outputTokens());
    }

    private Outcome call(String model, ObjectNode body, boolean json) {
        if (!properties.hasBaseUrl()) {
            telemetry.record(SLOT, model, 1, "config_error", 0, 0, " reason=missing_base_url");
            return failed(Kind.REJECTED, "config_error", 0, "");
        }
        if (!OllamaWindow.fits(body, properties.contextLength())) {
            telemetry.record(SLOT, model, 1, OllamaModelPort.PROMPT_TOO_LONG, 0, 0, "");
            return failed(Kind.REJECTED, OllamaModelPort.PROMPT_TOO_LONG, 0, "");
        }
        byte[] bytes = JSON.writeValueAsBytes(body);
        Observation observation = telemetry.start(SLOT, model, 1);
        long started = System.nanoTime();
        Outcome out;
        try (Observation.Scope ignored = observation.openScope()) {
            out = send(bytes, json);
        }
        telemetry.finish(observation, SLOT, model, 1, out.outcome(), out.status(), started, out.detail());
        return out;
    }

    private Outcome send(byte[] body, boolean json) {
        Raw raw;
        try {
            raw = restClient.post()
                    .uri(properties.endpoint() + "/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((request, response) -> new Raw(response.getStatusCode().value(),
                            response.getBody().readAllBytes()));
        } catch (RestClientException ex) {
            // Only the cause's type is kept: its text may carry the URL.
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            boolean interrupted = Thread.currentThread().isInterrupted();
            Kind kind = ioKind(ex);
            return failed(kind, interrupted ? "interrupted" : outcome(kind), 0,
                    " error=" + cause.getClass().getSimpleName());
        }
        return read(raw, json);
    }

    private static Outcome read(Raw raw, boolean json) {
        Kind kind = statusKind(raw.status());
        if (kind != null) {
            return failed(kind, outcome(kind), raw.status(), "");
        }
        JsonNode root = parse(raw.body());
        if (root == null || !root.isObject()) {
            return failed(Kind.UPSTREAM, outcome(Kind.UPSTREAM), raw.status(), " error=malformed_response");
        }
        int inputTokens = root.path("usage").path("prompt_tokens").asInt(0);
        int outputTokens = root.path("usage").path("completion_tokens").asInt(0);
        JsonNode choice = root.path("choices").path(0);
        String finishReason = text(choice.path("finish_reason"));
        String content = text(choice.path("message").path("content"));
        if (!"stop".equals(finishReason) || content == null || json && !isJson(content)) {
            return failed(Kind.UNUSABLE, outcome(Kind.UNUSABLE), raw.status(),
                    " finish_reason=" + finishReason + " error=unusable_answer");
        }
        return new Outcome(null, content, inputTokens, outputTokens, "answered", raw.status(),
                " input_tokens=" + inputTokens + " output_tokens=" + outputTokens);
    }

    private static Outcome failed(Kind kind, String outcome, int status, String detail) {
        return new Outcome(kind, null, 0, 0, outcome, status, detail);
    }

    private static ObjectNode body(String model, String systemInstruction, String userText, double temperature,
            int maxOutputTokens) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", ModelVendor.wireModel(model));
        ArrayNode messages = body.putArray("messages");
        if (systemInstruction != null && !systemInstruction.isBlank()) {
            messages.addObject().put("role", "system").put("content", systemInstruction);
        }
        messages.addObject().put("role", "user").put("content", userText);
        body.put("temperature", temperature);
        body.put("max_completion_tokens", maxOutputTokens);
        withoutThinking(body);
        return body;
    }

    private static JsonNode schema(String responseSchemaJson) {
        try {
            return JSON.readTree(responseSchemaJson);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("responseSchemaJson is not valid JSON", ex);
        }
    }

    private static boolean isJson(String text) {
        try {
            JSON.readTree(text);
            return true;
        } catch (JacksonException ex) {
            return false;
        }
    }
}

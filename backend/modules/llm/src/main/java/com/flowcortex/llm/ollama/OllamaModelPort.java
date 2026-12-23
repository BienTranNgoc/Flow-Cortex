package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.ark.ArkJsonSchema;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gateway.OutputTokenPolicy;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link ModelPort} over an Ollama server's OpenAI-compatible {@code /chat/completions}: one request per call,
 * no retries of its own, no key. The model id arrives with its {@code ollama/} prefix and goes out without it.
 * Failures are classified exactly as the Ark port classifies them. Nothing here keeps or logs a prompt, an
 * answer or the URL.
 */
public final class OllamaModelPort implements ModelPort {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The telemetry outcome of a request refused by {@link OllamaWindow}; callers see {@code REJECTED}. */
    static final String PROMPT_TOO_LONG = "prompt_too_long";

    private static final int TOO_MANY_REQUESTS = 429;

    private static final int MAX_CAUSE_DEPTH = 5;

    private record Raw(int status, byte[] body) {
    }

    private final OllamaProperties properties;

    private final Function<Duration, RestClient> clientFor;

    private final Map<Duration, RestClient> clients = new ConcurrentHashMap<>();

    /** @param clientFor the client whose every request gives up after the given read timeout, built once per timeout */
    public OllamaModelPort(OllamaProperties properties, Function<Duration, RestClient> clientFor) {
        this.properties = properties;
        this.clientFor = clientFor;
    }

    /** Usable exactly when a base URL is set; Ollama has no key. */
    @Override
    public boolean keyed() {
        return properties.hasBaseUrl();
    }

    @Override
    public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt) {
        ObjectNode request = jsonBody(attempt);
        if (!OllamaWindow.fits(request, properties.contextLength())) {
            return AttemptResult.failed(Kind.REJECTED, 0, PROMPT_TOO_LONG, "", false);
        }
        byte[] body = JSON.writeValueAsBytes(request);
        RestClient http = clients.computeIfAbsent(attempt.settings().callTimeout(), clientFor);
        Raw raw;
        try {
            raw = http.post()
                    .uri(properties.endpoint() + "/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((sent, response) -> new Raw(response.getStatusCode().value(),
                            response.getBody().readAllBytes()));
        } catch (RestClientException ex) {
            // Only the cause's type is kept: its text may carry the URL.
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            boolean interrupted = Thread.currentThread().isInterrupted();
            Kind kind = ioKind(ex);
            return AttemptResult.failed(kind, 0, interrupted ? "interrupted" : outcome(kind),
                    " error=" + cause.getClass().getSimpleName(), interrupted);
        }
        return read(attempt.model(), raw);
    }

    @Override
    public AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice) {
        return AttemptResult.failed(Kind.REJECTED, 0, outcome(Kind.REJECTED), " error=speech_unsupported", false);
    }

    private static ObjectNode jsonBody(JsonAttempt attempt) {
        String model = attempt.model();
        ObjectNode body = JSON.createObjectNode();
        body.put("model", ModelVendor.wireModel(model));
        ArrayNode messages = body.putArray("messages");
        if (attempt.request().systemInstruction() != null) {
            messages.addObject().put("role", "system").put("content", attempt.request().systemInstruction());
        }
        ObjectNode user = messages.addObject().put("role", "user");
        List<LlmImage> images = attempt.request().images();
        if (images.isEmpty()) {
            user.put("content", attempt.request().userText());
        } else {
            addParts(user.putArray("content"), attempt.request().userText(), images);
        }
        if (attempt.schema() != null) {
            ObjectNode jsonSchema = body.putObject("response_format").put("type", "json_schema")
                    .putObject("json_schema").put("name", "response");
            jsonSchema.set("schema", ArkJsonSchema.of(attempt.schema()));
        } else {
            body.putObject("response_format").put("type", "json_object");
        }
        if (attempt.request().temperature() != null) {
            body.put("temperature", attempt.request().temperature());
        }
        body.put("max_completion_tokens", OutputTokenPolicy.jsonCap(model));
        withoutThinking(body);
        return body;
    }

    /** The question, then each image after its label, in the order the Gemini port sends them. */
    private static void addParts(ArrayNode content, String userText, List<LlmImage> images) {
        content.addObject().put("type", "text").put("text", userText);
        for (LlmImage image : images) {
            content.addObject().put("type", "text").put("text", image.label());
            content.addObject().put("type", "image_url").putObject("image_url").put("url",
                    "data:" + image.mimeType() + ";base64," + Base64.getEncoder().encodeToString(image.bytes()));
        }
    }

    /** Ollama lets a thinking model think unless the request says otherwise; a local model has no time for it. */
    static void withoutThinking(ObjectNode body) {
        body.put("reasoning_effort", "none");
    }

    private static AttemptResult<LlmJsonResult> read(String model, Raw raw) {
        Kind kind = statusKind(raw.status());
        if (kind != null) {
            return AttemptResult.failed(kind, raw.status(), outcome(kind), "", false);
        }
        JsonNode root = parse(raw.body());
        if (root == null || !root.isObject()) {
            return AttemptResult.failed(Kind.UPSTREAM, raw.status(), outcome(Kind.UPSTREAM),
                    " error=malformed_response", false);
        }
        int inputTokens = root.path("usage").path("prompt_tokens").asInt(0);
        int outputTokens = root.path("usage").path("completion_tokens").asInt(0);
        JsonNode choice = root.path("choices").path(0);
        String finishReason = text(choice.path("finish_reason"));
        String content = text(choice.path("message").path("content"));
        String served = text(root.path("model"));
        String unusableDetail = " finish_reason=" + finishReason + " error=unusable_answer";
        if (content != null && !isJson(content)) {
            return AttemptResult.unparsed(new AttemptResult.Unparsed(content, "stop".equals(finishReason),
                    served == null ? model : served, inputTokens, outputTokens), raw.status(), unusableDetail);
        }
        if (!"stop".equals(finishReason) || content == null) {
            return AttemptResult.read(new LlmJsonResult.Failed(Kind.UNUSABLE), Kind.UNUSABLE, raw.status(),
                    outcome(Kind.UNUSABLE), unusableDetail);
        }
        return AttemptResult.read(
                new LlmJsonResult.Answered(content, served == null ? model : served, inputTokens, outputTokens), null,
                raw.status(), "answered", " input_tokens=" + inputTokens + " output_tokens=" + outputTokens);
    }

    static JsonNode parse(byte[] body) {
        try {
            return JSON.readTree(body);
        } catch (JacksonException ex) {
            return null;
        }
    }

    static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }

    private static boolean isJson(String text) {
        try {
            JSON.readTree(text);
            return true;
        } catch (JacksonException ex) {
            return false;
        }
    }

    static Kind statusKind(int status) {
        if (status >= 200 && status < 300) {
            return null;
        }
        if (status == TOO_MANY_REQUESTS) {
            return Kind.QUOTA_EXCEEDED;
        }
        return status >= 400 && status < 500 ? Kind.REJECTED : Kind.UPSTREAM;
    }

    static Kind ioKind(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSE_DEPTH; depth++, cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException
                    || cause instanceof UnknownHostException || cause instanceof NoRouteToHostException) {
                return Kind.UNREACHABLE;
            }
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return Kind.TIMEOUT;
            }
        }
        return Kind.UPSTREAM;
    }

    static String outcome(Kind kind) {
        return kind == Kind.REJECTED ? "config_error" : kind.name().toLowerCase(Locale.ROOT);
    }
}

package com.flowcortex.llm.ark;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.api.LlmVideo;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort;
import com.flowcortex.llm.gateway.OutputTokenPolicy;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link ModelPort} over BytePlus ModelArk's OpenAI-compatible {@code /chat/completions}: one request per
 * call, no retries of its own. The key travels in the {@code Authorization} header only; nothing here keeps
 * a prompt, an answer, a video, a file id or a provider message.
 */
public final class ArkModelPort implements ModelPort {

    /** A video that rides in the user message: its bytes inline, or a file already uploaded to the Files API. */
    public sealed interface Video {

        double fps();

        /** The bytes go in the request as a {@code data:} URI. */
        record Inline(byte[] bytes, String mimeType, double fps) implements Video {
        }

        /** The Files API id of a video that is already {@code active}. */
        record Uploaded(String fileId, double fps) implements Video {
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final int TOO_MANY_REQUESTS = 429;

    private static final int BAD_REQUEST = 400;

    private static final int MAX_CAUSE_DEPTH = 5;

    private static final String SENSITIVE_CONTENT = "SensitiveContentDetected";

    private static final Pattern PROVIDER_CODE = Pattern.compile("[A-Za-z0-9._-]{1,80}");

    private record Raw(int status, byte[] body) {
    }

    private final ArkProperties properties;

    private final Function<Duration, RestClient> clientFor;

    private final Map<Duration, RestClient> clients = new ConcurrentHashMap<>();

    /** @param clientFor the client whose every request gives up after the given read timeout, built once per timeout */
    public ArkModelPort(ArkProperties properties, Function<Duration, RestClient> clientFor) {
        this.properties = properties;
        this.clientFor = clientFor;
    }

    @Override
    public boolean keyed() {
        return properties.hasApiKey();
    }

    @Override
    public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt) {
        return sendJson(attempt, videoOf(attempt));
    }

    /** The request's video as the file the gateway uploaded for it, or inline when none was uploaded. */
    private static Video videoOf(JsonAttempt attempt) {
        LlmVideo video = attempt.request().video();
        if (video == null) {
            return null;
        }
        return attempt.videoFileId() != null ? new Video.Uploaded(attempt.videoFileId(), video.fps())
                : new Video.Inline(video.bytes(), video.mimeType(), video.fps());
    }

    /** As {@link #sendJson(JsonAttempt)}, with {@code video} (when not {@code null}) in the user message. */
    public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt, Video video) {
        byte[] body = JSON.writeValueAsBytes(jsonBody(attempt, video));
        RestClient http = clients.computeIfAbsent(attempt.settings().callTimeout(), clientFor);
        Raw raw;
        try {
            raw = http.post()
                    .uri(properties.endpoint() + "/chat/completions")
                    .header("Authorization", "Bearer " + properties.apiKey())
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
            return AttemptResult.failed(kind, 0, interrupted ? "interrupted" : outcome(kind),
                    " error=" + cause.getClass().getSimpleName(), interrupted);
        }
        return read(attempt.model(), raw);
    }

    @Override
    public AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice) {
        return AttemptResult.failed(Kind.REJECTED, 0, outcome(Kind.REJECTED), " error=speech_unsupported", false);
    }

    private ObjectNode jsonBody(JsonAttempt attempt, Video video) {
        String model = attempt.model();
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        ArrayNode messages = body.putArray("messages");
        if (attempt.request().systemInstruction() != null) {
            messages.addObject().put("role", "system").put("content", attempt.request().systemInstruction());
        }
        ObjectNode user = messages.addObject().put("role", "user");
        if (video == null) {
            user.put("content", attempt.request().userText());
        } else {
            ArrayNode parts = user.putArray("content");
            parts.addObject().put("type", "text").put("text", attempt.request().userText());
            ObjectNode part = parts.addObject().put("type", "video_url").putObject("video_url");
            switch (video) {
                case Video.Inline inline -> part.put("url", "data:" + inline.mimeType() + ";base64,"
                        + Base64.getEncoder().encodeToString(inline.bytes()));
                case Video.Uploaded uploaded -> part.put("file_id", uploaded.fileId());
            }
            part.put("fps", video.fps());
        }
        if (attempt.schema() != null) {
            ObjectNode jsonSchema = body.putObject("response_format").put("type", "json_schema")
                    .putObject("json_schema").put("name", "response").put("strict", properties.strictSchema(model));
            jsonSchema.set("schema", ArkJsonSchema.of(attempt.schema()));
        } else {
            body.putObject("response_format").put("type", "json_object");
        }
        if (attempt.request().temperature() != null) {
            body.put("temperature", attempt.request().temperature());
        }
        body.put("max_completion_tokens", OutputTokenPolicy.jsonCap(model));
        if ("off".equalsIgnoreCase(attempt.settings().thinking())) {
            body.putObject("thinking").put("type", "disabled");
        }
        return body;
    }

    private static AttemptResult<LlmJsonResult> read(String model, Raw raw) {
        JsonNode root = parse(raw.body());
        if (raw.status() == BAD_REQUEST) {
            String code = errorCode(root);
            if (code != null && code.contains(SENSITIVE_CONTENT)) {
                String reason = PROVIDER_CODE.matcher(code).matches() ? code : SENSITIVE_CONTENT;
                return AttemptResult.read(new LlmJsonResult.Blocked(reason), null, raw.status(), "blocked",
                        " reason=" + reason);
            }
        }
        Kind kind = statusKind(raw.status());
        if (kind != null) {
            return AttemptResult.failed(kind, raw.status(), outcome(kind), "", false);
        }
        if (root == null || !root.isObject()) {
            return AttemptResult.failed(Kind.UPSTREAM, raw.status(), outcome(Kind.UPSTREAM),
                    " error=malformed_response", false);
        }
        int inputTokens = root.path("usage").path("prompt_tokens").asInt(0);
        int outputTokens = root.path("usage").path("completion_tokens").asInt(0);
        JsonNode choice = root.path("choices").path(0);
        String finishReason = text(choice.path("finish_reason"));
        if ("content_filter".equals(finishReason)) {
            return AttemptResult.read(new LlmJsonResult.Blocked("content_filter"), null, raw.status(), "blocked",
                    " reason=content_filter input_tokens=" + inputTokens + " output_tokens=" + outputTokens);
        }
        String content = text(choice.path("message").path("content"));
        String unusableDetail = " finish_reason=" + finishReason + " error=unusable_answer";
        if (content != null && !isJson(content)) {
            String served = text(root.path("model"));
            return AttemptResult.unparsed(new AttemptResult.Unparsed(content, "stop".equals(finishReason),
                    served == null ? model : served, inputTokens, outputTokens), raw.status(), unusableDetail);
        }
        if (!"stop".equals(finishReason) || content == null) {
            return AttemptResult.read(new LlmJsonResult.Failed(Kind.UNUSABLE), Kind.UNUSABLE, raw.status(),
                    outcome(Kind.UNUSABLE), unusableDetail);
        }
        String served = text(root.path("model"));
        return AttemptResult.read(
                new LlmJsonResult.Answered(content, served == null ? model : served, inputTokens, outputTokens), null,
                raw.status(), "answered", " input_tokens=" + inputTokens + " output_tokens=" + outputTokens);
    }

    private static JsonNode parse(byte[] body) {
        try {
            return JSON.readTree(body);
        } catch (JacksonException ex) {
            return null;
        }
    }

    private static String errorCode(JsonNode root) {
        return root == null ? null : text(root.path("error").path("code"));
    }

    private static String text(JsonNode node) {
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

    private static Kind statusKind(int status) {
        if (status >= 200 && status < 300) {
            return null;
        }
        if (status == TOO_MANY_REQUESTS) {
            return Kind.QUOTA_EXCEEDED;
        }
        return status >= 400 && status < 500 ? Kind.REJECTED : Kind.UPSTREAM;
    }

    private static Kind ioKind(Throwable failure) {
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

    private static String outcome(Kind kind) {
        return kind == Kind.REJECTED ? "config_error" : kind.name().toLowerCase(Locale.ROOT);
    }
}

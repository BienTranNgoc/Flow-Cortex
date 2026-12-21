package com.flowcortex.llm.tts;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort;
import com.flowcortex.llm.gateway.ModelVendor;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link ModelPort} over the self-hosted TTS service's OpenAI-style {@code POST /v1/audio/speech}: speech only,
 * no key, one request per call and no retries of its own. The model id arrives with its {@code tts/} prefix and
 * goes out without it. A connection failure, a timeout and a 5xx fail the attempt so the slot retries or moves
 * on; a 4xx is a rejection. Nothing here keeps or logs the text, the audio or the URL.
 */
public final class TtsModelPort implements ModelPort {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final int MAX_CAUSE_DEPTH = 5;

    /** Ends in terminal punctuation, optionally followed by closing quotes or brackets. */
    private static final Pattern TERMINAL_END = Pattern.compile("[.!?…][\"'”’»)\\]]*\\s*$");

    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};

    private record Raw(int status, byte[] body) {
    }

    private final TtsProperties properties;

    private final RestClient http;

    /** @param clientFor the client whose every request gives up after the given read timeout */
    public TtsModelPort(TtsProperties properties, Function<Duration, RestClient> clientFor) {
        this.properties = properties;
        this.http = clientFor.apply(properties.timeout());
    }

    /** Usable exactly when a base URL is set; the service has no key. */
    @Override
    public boolean keyed() {
        return properties.hasBaseUrl();
    }

    /** The service voices text only: a JSON request is rejected so the slot moves on to its next model. */
    @Override
    public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt) {
        return AttemptResult.failed(Kind.REJECTED, 0, outcome(Kind.REJECTED), " error=json_unsupported", false);
    }

    /**
     * Voices {@code text} in one request when it fits {@code max-chars-per-request}, else in ordered parts split at
     * {@link LlmSlots#SPEECH_PAUSE} and joined into one WAV. The pause tag is Gemini-only markup that this service
     * would read aloud, so it never reaches it: inside a part the lines are joined by a plain sentence break (a
     * space after terminal punctuation, else ". "). The first part that fails ends the call with that part's
     * outcome and no audio.
     */
    @Override
    public AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice) {
        List<String> parts = parts(text, properties.maxCharsPerRequest());
        if (parts.size() == 1) {
            return sendPart(model, parts.get(0), voice);
        }
        List<byte[]> wavs = new ArrayList<>(parts.size());
        for (String part : parts) {
            AttemptResult<LlmSpeechResult> sent = sendPart(model, part, voice);
            if (sent.failure() != null || !(sent.result() instanceof LlmSpeechResult.Spoken spoken)) {
                return sent;
            }
            wavs.add(spoken.wav());
        }
        byte[] joined = WavJoin.join(wavs);
        if (joined == null) {
            return AttemptResult.read(null, Kind.UNUSABLE, 200, outcome(Kind.UNUSABLE), " error=part_format");
        }
        return AttemptResult.read(new LlmSpeechResult.Spoken(joined, model), null, 200, "answered", "");
    }

    /** The lines of {@code text} grouped, in order, into parts of at most {@code max} characters; a longer line stays alone. */
    static List<String> parts(String text, int max) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split(Pattern.quote(LlmSlots.SPEECH_PAUSE), -1)) {
            if (line.isBlank()) {
                continue;
            }
            String sep = current.length() == 0 ? "" : TERMINAL_END.matcher(current).find() ? " " : ". ";
            if (current.length() > 0 && current.length() + sep.length() + line.length() > max) {
                parts.add(current.toString());
                current.setLength(0);
                sep = "";
            }
            current.append(sep).append(line);
        }
        if (current.length() > 0) {
            parts.add(current.toString());
        }
        return parts.isEmpty() ? List.of(text.replace(LlmSlots.SPEECH_PAUSE, " ").strip()) : parts;
    }

    private AttemptResult<LlmSpeechResult> sendPart(String model, String text, String voice) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", ModelVendor.wireModel(model));
        body.put("input", text);
        body.put("voice", voice);
        body.put("response_format", "wav");
        Raw raw;
        try {
            raw = http.post()
                    .uri(properties.endpoint() + "/v1/audio/speech")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsBytes(body))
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
        Kind kind = statusKind(raw.status());
        if (kind != null) {
            return AttemptResult.failed(kind, raw.status(), outcome(kind), "", false);
        }
        if (!startsWithRiff(raw.body())) {
            return AttemptResult.read(null, Kind.UNUSABLE, raw.status(), outcome(Kind.UNUSABLE), " error=no_audio");
        }
        return AttemptResult.read(new LlmSpeechResult.Spoken(raw.body(), model), null, raw.status(), "answered", "");
    }

    private static boolean startsWithRiff(byte[] body) {
        if (body.length < RIFF.length) {
            return false;
        }
        for (int i = 0; i < RIFF.length; i++) {
            if (body[i] != RIFF[i]) {
                return false;
            }
        }
        return true;
    }

    private static Kind statusKind(int status) {
        if (status >= 200 && status < 300) {
            return null;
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

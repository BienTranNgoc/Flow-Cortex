package com.flowcortex.llm.image.gemini;

import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.vendor.VendorCall;
import com.flowcortex.llm.vendor.VendorFailure;
import com.flowcortex.llm.vendor.VendorHttp;
import com.flowcortex.llm.vendor.VendorRedaction;
import com.flowcortex.llm.vendor.VendorResponse;
import com.flowcortex.llm.vendor.VendorResult;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Gemini image models, called through {@code generateContent} on the Gemini API directly. A model may answer
 * with no image on identical input, so an empty answer is retried (not a safety block); the whole call, retries
 * included, stays inside {@code deadline}. Logs the model, outcome and latency only: never the key, a prompt or
 * the vendor's body.
 */
public final class GeminiImageAdapter implements ImageModelAdapter {

    static final String PROVIDER_KEY = "gemini-image";

    static final String API_KEY_HEADER = "x-goog-api-key";

    /** Model key to the Gemini model id sent to {@code generateContent}. */
    static final Map<String, String> VENDOR_MODELS = Map.of(
            "nano-banana-pro", "gemini-3-pro-image",
            "nano-banana-2", "gemini-3.1-flash-image",
            "nano-banana-2-lite", "gemini-3.1-flash-lite-image");

    private static final Logger LOG = LoggerFactory.getLogger(GeminiImageAdapter.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final int MAX_ATTEMPTS = 3;

    private static final Duration NO_IMAGE_BACKOFF = Duration.ofMillis(1500);

    private static final int DETAIL_CHARS = 300;

    private static final Set<String> HARD_BLOCKS = Set.of("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "RECITATION");

    private static final String DEFAULT_MEDIA_TYPE = "image/jpeg";

    private final GeminiProperties properties;

    private final Duration deadline;

    private final VendorHttp http;

    private final VendorHttp.Sleeper sleeper;

    /**
     * @param deadline the most one call may take in all, {@code flowcortex.llm.image.deadline}
     * @param sleeper  the wait between two empty answers; tests replace it
     */
    public GeminiImageAdapter(GeminiProperties properties, Duration deadline, VendorHttp http,
            VendorHttp.Sleeper sleeper) {
        this.properties = properties;
        this.deadline = deadline;
        this.http = http;
        this.sleeper = sleeper;
    }

    @Override
    public String providerKey() {
        return PROVIDER_KEY;
    }

    @Override
    public Set<String> modelKeys() {
        return VENDOR_MODELS.keySet();
    }

    @Override
    public ImageOutcome generate(String modelKey, ImageRequest request, ImageModelFacts facts) {
        String vendorModel = VENDOR_MODELS.get(modelKey);
        if (vendorModel == null) {
            return new Failed(Reason.INVALID_REQUEST, null, "model is not served by " + PROVIDER_KEY);
        }
        String apiKey = properties.apiKey();
        if (apiKey == null || apiKey.isBlank()) {
            return new Failed(Reason.NOT_CONFIGURED, null, "the Gemini API key is not set");
        }
        long started = System.nanoTime();
        ImageOutcome outcome = callWithRetries(vendorModel, apiKey, request, started);
        LOG.info("llm.image provider={} model={} outcome={} latency_ms={}", PROVIDER_KEY, modelKey, outcomeName(outcome),
                (System.nanoTime() - started) / 1_000_000);
        return outcome;
    }

    private ImageOutcome callWithRetries(String vendorModel, String apiKey, ImageRequest request, long startedNanos) {
        byte[] body = requestBody(request);
        List<String> secrets = List.of(apiKey);
        for (int attempt = 1;; attempt++) {
            Duration remaining = deadline.minusNanos(System.nanoTime() - startedNanos);
            if (remaining.isNegative() || remaining.isZero()) {
                return new Failed(Reason.TIMEOUT, null, "the image deadline passed");
            }
            VendorResult<VendorResponse> result = http.send(call(vendorModel, apiKey, body, remaining));
            if (result instanceof VendorResult.Failed<VendorResponse> failed) {
                return mapped(failed.failure(), secrets);
            }
            Answer answer = read(((VendorResult.Ok<VendorResponse>) result).value().body());
            if (answer.image() != null) {
                return new Generated(List.of(answer.image()));
            }
            if (answer.failure() != null) {
                return answer.failure();
            }
            if (answer.hardBlock() != null) {
                String code = VendorRedaction.excerpt(answer.hardBlock(), DETAIL_CHARS, secrets);
                return new Failed(Reason.CONTENT_REFUSED, code, "Gemini blocked the request: " + code);
            }
            if (attempt == MAX_ATTEMPTS) {
                return new Failed(Reason.NO_RESULT, null, "Gemini returned no image in " + MAX_ATTEMPTS + " tries");
            }
            LOG.warn("llm.image provider={} attempt={}/{} returned no image, retrying", PROVIDER_KEY, attempt,
                    MAX_ATTEMPTS);
            try {
                sleeper.sleep(NO_IMAGE_BACKOFF);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new Failed(Reason.VENDOR_UNAVAILABLE, null, "interrupted while waiting to retry");
            }
        }
    }

    private VendorCall call(String vendorModel, String apiKey, byte[] body, Duration remaining) {
        String base = properties.baseUrl().toString();
        String endpoint = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return VendorCall.post(endpoint + "/models/" + vendorModel + ":generateContent",
                List.of(properties.baseUrl().getHost()), remaining, "application/json", body)
                .header(API_KEY_HEADER, apiKey);
    }

    private static byte[] requestBody(ImageRequest request) {
        List<Object> parts = new ArrayList<>();
        parts.add(Map.of("text", request.prompt()));
        for (ReferenceImage reference : request.referenceImages()) {
            parts.add(Map.of("inlineData", Map.of("mimeType", reference.mediaType(), "data",
                    Base64.getEncoder().encodeToString(reference.bytes()))));
        }
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("responseModalities", List.of("IMAGE"));
        if (request.aspectRatio() != null && !request.aspectRatio().isBlank()) {
            generationConfig.put("imageConfig", Map.of("aspectRatio", request.aspectRatio()));
        }
        Map<String, Object> body = Map.of("contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", generationConfig);
        return JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
    }

    /** What one answer held: an image, a hard block, an unusable body, or none of them (an empty answer). */
    private record Answer(GeneratedImage image, String hardBlock, Failed failure) {
    }

    private static Answer read(byte[] body) {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (JacksonException e) {
            return new Answer(null, null, new Failed(Reason.VENDOR_REJECTED, null, "the answer was not JSON"));
        }
        JsonNode candidate = root.path("candidates").path(0);
        for (JsonNode part : candidate.path("content").path("parts")) {
            String data = part.path("inlineData").path("data").asString("");
            if (data.isEmpty()) {
                continue;
            }
            try {
                String mediaType = part.path("inlineData").path("mimeType").asString("");
                return new Answer(new GeneratedImage(Base64.getDecoder().decode(data),
                        mediaType.isBlank() ? DEFAULT_MEDIA_TYPE : mediaType), null, null);
            } catch (IllegalArgumentException e) {
                return new Answer(null, null, new Failed(Reason.VENDOR_REJECTED, null, "the image was not base64"));
            }
        }
        String finish = candidate.path("finishReason").asString("");
        if (HARD_BLOCKS.contains(finish)) {
            return new Answer(null, finish, null);
        }
        String block = root.path("promptFeedback").path("blockReason").asString("");
        return new Answer(null, HARD_BLOCKS.contains(block) ? block : null, null);
    }

    private static Failed mapped(VendorFailure failure, List<String> secrets) {
        String detail = failure.detail();
        if (!failure.vendorCode().isEmpty()) {
            detail = detail + " (code " + VendorRedaction.excerpt(failure.vendorCode(), DETAIL_CHARS, secrets) + ")";
        }
        return new Failed(Reason.valueOf(failure.reason().name()),
                failure.vendorStatus().isEmpty() ? null : failure.vendorStatus(), detail);
    }

    private static String outcomeName(ImageOutcome outcome) {
        return outcome instanceof Failed failed ? failed.reason().name() : "ok";
    }
}

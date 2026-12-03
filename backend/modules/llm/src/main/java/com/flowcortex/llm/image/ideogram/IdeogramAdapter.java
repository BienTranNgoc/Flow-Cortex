package com.flowcortex.llm.image.ideogram;

import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageModelFacts.Choice;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.vendor.VendorCall;
import com.flowcortex.llm.vendor.VendorCall.Classified;
import com.flowcortex.llm.vendor.VendorFailure;
import com.flowcortex.llm.vendor.VendorHttp;
import com.flowcortex.llm.vendor.VendorRedaction;
import com.flowcortex.llm.vendor.VendorResponse;
import com.flowcortex.llm.vendor.VendorResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ideogram v3 over its multipart API: {@code /generate}, or {@code /remix} when the request carries a reference
 * image. Each result URL is downloaded inside the call because it expires after about an hour. Logs one line
 * per call (model, outcome, latency); never the key, a prompt or a URL.
 */
public final class IdeogramAdapter implements ImageModelAdapter {

    public static final String PROVIDER_KEY = "ideogram";

    /** The rendering speed is the model: each key is one price tier. */
    private static final Map<String, String> RENDERING_SPEEDS = Map.of("ideogram-v3-turbo", "TURBO",
            "ideogram-v3-default", "DEFAULT", "ideogram-v3-quality", "QUALITY");

    public static final Set<String> MODEL_KEYS = RENDERING_SPEEDS.keySet();

    static final List<String> HOSTS = List.of("api.ideogram.ai", "*.ideogram.ai");

    private static final Logger LOG = LoggerFactory.getLogger(IdeogramAdapter.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String PRODUCTION_BASE = "https://api.ideogram.ai";

    private static final int EXCERPT_CHARS = 300;

    private static final int UNPROCESSABLE = 422;

    private static final Pattern REFERENCE_TYPE = Pattern.compile("image/(png|jpeg|webp)");

    private static final Map<String, String> STYLE_TYPES = Map.of("auto", "AUTO", "photoreal", "REALISTIC",
            "illustration", "GENERAL", "vector", "DESIGN", "graphic_design", "DESIGN");

    private final String apiKey;

    private final VendorHttp http;

    private final Duration deadline;

    private final String baseUrl;

    private final List<String> hosts;

    /** @param deadline bounds the generate call and each download (the shared image deadline setting) */
    public IdeogramAdapter(String apiKey, VendorHttp http, Duration deadline) {
        this(apiKey, http, deadline, PRODUCTION_BASE, HOSTS);
    }

    IdeogramAdapter(String apiKey, VendorHttp http, Duration deadline, String baseUrl, List<String> hosts) {
        this.apiKey = apiKey == null ? "" : apiKey;
        this.http = http;
        this.deadline = deadline;
        this.baseUrl = baseUrl;
        this.hosts = List.copyOf(hosts);
    }

    @Override
    public String providerKey() {
        return PROVIDER_KEY;
    }

    @Override
    public Set<String> modelKeys() {
        return MODEL_KEYS;
    }

    @Override
    public ImageOutcome generate(String modelKey, ImageRequest request, ImageModelFacts facts) {
        long started = System.nanoTime();
        ImageOutcome outcome = run(modelKey, request, facts);
        LOG.info("llm.image provider={} model={} outcome={} latency_ms={}", PROVIDER_KEY, modelKey,
                outcome instanceof Failed failed ? failed.reason() : "ok", (System.nanoTime() - started) / 1_000_000);
        return outcome;
    }

    private ImageOutcome run(String modelKey, ImageRequest request, ImageModelFacts facts) {
        if (!RENDERING_SPEEDS.containsKey(modelKey)) {
            return new Failed(ImageOutcome.Reason.INVALID_REQUEST, null, "model");
        }
        if (apiKey.isBlank()) {
            return new Failed(ImageOutcome.Reason.NOT_CONFIGURED, null, "no Ideogram API key is configured");
        }
        Optional<ReferenceImage> reference = request.referenceImages().stream().findFirst();
        String path = reference.isPresent() ? "/v1/ideogram-v3/remix" : "/v1/ideogram-v3/generate";
        Multipart form = form(request, facts, reference, RENDERING_SPEEDS.get(modelKey));
        VendorCall call = VendorCall.post(baseUrl + path, hosts, deadline, form.contentType(), form.build())
                .header("Api-Key", apiKey)
                .errorClassifier(IdeogramAdapter::classify);
        List<String> secrets = VendorRedaction.secretsOf(call.headers());
        return switch (http.send(call)) {
            case VendorResult.Failed<VendorResponse> failed -> failed(failed.failure(), secrets);
            case VendorResult.Ok<VendorResponse> ok -> deliver(ok.value(), secrets);
        };
    }

    /** The same rule as {@code ImageRequestCheck}: a blank string is not set. */
    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    private static Multipart form(ImageRequest request, ImageModelFacts facts, Optional<ReferenceImage> reference,
            String renderingSpeed) {
        String aspect = isSet(request.aspectRatio()) ? request.aspectRatio()
                : facts.aspectRatio().flatMap(Choice::defaultValue).orElse("1:1");
        int count = request.count() != null ? request.count() : facts.defaultCount();
        Multipart form = new Multipart().text("prompt", request.prompt())
                .text("rendering_speed", renderingSpeed)
                .text("aspect_ratio", aspect.replace(':', 'x').toLowerCase(Locale.ROOT))
                .text("num_images", String.valueOf(count));
        if (isSet(request.style())) {
            form.text("style_type", STYLE_TYPES.getOrDefault(request.style(), "AUTO"));
        }
        if (isSet(request.magicPrompt())) {
            form.text("magic_prompt", request.magicPrompt());
        }
        if (request.seed() != null) {
            form.text("seed", String.valueOf(request.seed()));
        }
        if (isSet(request.negativePrompt())) {
            form.text("negative_prompt", request.negativePrompt());
        }
        reference.ifPresent(image -> {
            boolean known = REFERENCE_TYPE.matcher(image.mediaType()).matches();
            form.file("image", "reference." + (known ? image.mediaType().substring("image/".length()) : "png"),
                    known ? image.mediaType() : "application/octet-stream", image.bytes());
            if (request.imageWeight() != null) {
                form.text("image_weight", String.valueOf(request.imageWeight()));
            }
        });
        return form;
    }

    private static Optional<Classified> classify(int status, byte[] body) {
        return status == UNPROCESSABLE
                ? Optional.of(new Classified(VendorFailure.Reason.CONTENT_REFUSED, ""))
                : Optional.empty();
    }

    private ImageOutcome deliver(VendorResponse response, List<String> secrets) {
        JsonNode data;
        try {
            data = JSON.readTree(response.body()).path("data");
        } catch (JacksonException e) {
            return new Failed(ImageOutcome.Reason.VENDOR_REJECTED, String.valueOf(response.status()),
                    "the answer is not JSON");
        }
        if (!data.isArray()) {
            return new Failed(ImageOutcome.Reason.VENDOR_REJECTED, String.valueOf(response.status()),
                    "the answer has no image list");
        }
        List<String> urls = new ArrayList<>();
        for (JsonNode item : data) {
            JsonNode safe = item.path("is_image_safe");
            if (safe.isBoolean() && !safe.asBoolean()) {
                return new Failed(ImageOutcome.Reason.CONTENT_REFUSED, null, "is_image_safe=false");
            }
            String url = item.path("url").asString("");
            if (!url.isBlank()) {
                urls.add(url);
            }
        }
        if (urls.isEmpty()) {
            return new Failed(ImageOutcome.Reason.NO_RESULT, null, "Ideogram returned no images");
        }
        List<GeneratedImage> images = new ArrayList<>();
        for (String url : urls.subList(0, Math.min(urls.size(), 4))) {
            VendorResult<VendorResponse> downloaded = http.send(VendorCall.get(url, hosts, deadline));
            if (downloaded instanceof VendorResult.Failed<VendorResponse> failed) {
                return failed(failed.failure(), secrets);
            }
            VendorResponse image = ((VendorResult.Ok<VendorResponse>) downloaded).value();
            images.add(new GeneratedImage(image.body(), mediaTypeOf(image)));
        }
        return new Generated(images);
    }

    private static String mediaTypeOf(VendorResponse image) {
        return image.header("content-type").map(type -> type.split(";")[0].strip().toLowerCase(Locale.ROOT))
                .filter(type -> type.startsWith("image/")).orElse("image/png");
    }

    private static Failed failed(VendorFailure failure, List<String> secrets) {
        String detail = failure.vendorCode().isEmpty() ? failure.detail()
                : "code=" + failure.vendorCode() + " " + failure.detail();
        return new Failed(ImageOutcome.Reason.valueOf(failure.reason().name()),
                failure.vendorStatus().isEmpty() ? null : failure.vendorStatus(),
                VendorRedaction.excerpt(detail, EXCERPT_CHARS, secrets));
    }
}

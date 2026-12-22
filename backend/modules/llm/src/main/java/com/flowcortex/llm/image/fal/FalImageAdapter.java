package com.flowcortex.llm.image.fal;

import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageModelFacts.Choice;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.vendor.FalClient;
import com.flowcortex.llm.vendor.FalClient.FalResult;
import com.flowcortex.llm.vendor.VendorCall;
import com.flowcortex.llm.vendor.VendorFailure;
import com.flowcortex.llm.vendor.VendorHttp;
import com.flowcortex.llm.vendor.VendorRedaction;
import com.flowcortex.llm.vendor.VendorResponse;
import com.flowcortex.llm.vendor.VendorResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code nano-banana} on the fal queue (text endpoint, or the edit endpoint when the request carries reference
 * images) and {@code imagen-4} on fal's sync endpoint. Result images are downloaded inside the call, from
 * {@code *.fal.media} only, and never with the key.
 */
public final class FalImageAdapter implements ImageModelAdapter {

    public static final String NANO_BANANA = "nano-banana";

    public static final String IMAGEN_4 = "imagen-4";

    /** Both model keys, in the order the provider lists them. */
    static final List<String> MODEL_KEYS = List.of(NANO_BANANA, IMAGEN_4);

    static final List<String> IMAGE_HOSTS = List.of("*.fal.media");

    static final Duration POLL_INTERVAL = Duration.ofSeconds(3);

    static final Duration SYNC_DEADLINE = Duration.ofSeconds(60);

    private static final String NANO_BANANA_ENDPOINT = "fal-ai/nano-banana";

    private static final String NANO_BANANA_EDIT_ENDPOINT = "fal-ai/nano-banana/edit";

    private static final String IMAGEN_4_ENDPOINT = "fal-ai/imagen4/preview/fast";

    private static final Duration DOWNLOAD_DEADLINE = Duration.ofSeconds(60);

    private static final String FALLBACK_ASPECT = "1:1";

    private static final String FALLBACK_FORMAT = "jpeg";

    private static final int CODE_CHARS = 80;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final VendorHttp http;

    /** {@code null} when the key is blank: every call then fails as not configured, without a request. */
    private final FalClient client;

    private final List<String> imageHosts;

    private final Duration pollInterval;

    private final Duration deadline;

    private final Duration syncDeadline;

    /** {@code deadline} bounds a queued job from its first poll to completion (the shared image deadline). */
    public FalImageAdapter(VendorHttp http, String apiKey, Duration deadline) {
        this(http, apiKey == null || apiKey.isBlank() ? null : new FalClient(http, apiKey), IMAGE_HOSTS,
                POLL_INTERVAL, deadline, SYNC_DEADLINE);
    }

    FalImageAdapter(VendorHttp http, FalClient client, List<String> imageHosts, Duration pollInterval,
            Duration deadline, Duration syncDeadline) {
        this.http = http;
        this.client = client;
        this.imageHosts = List.copyOf(imageHosts);
        this.pollInterval = pollInterval;
        this.deadline = deadline;
        this.syncDeadline = syncDeadline;
    }

    @Override
    public String providerKey() {
        return FalRegisteredProvider.KEY;
    }

    @Override
    public Set<String> modelKeys() {
        return Set.copyOf(MODEL_KEYS);
    }

    @Override
    public ImageOutcome generate(String modelKey, ImageRequest request, ImageModelFacts facts) {
        if (!MODEL_KEYS.contains(modelKey)) {
            return new ImageOutcome.Failed(Reason.INVALID_REQUEST, null, "not a fal model: " + modelKey);
        }
        if (client == null) {
            return new ImageOutcome.Failed(Reason.NOT_CONFIGURED, null,
                    FalRegisteredProvider.API_KEY_SETTING + " is not set");
        }
        String format = textOrDefault(request.outputFormat(), facts.outputFormat(), FALLBACK_FORMAT);
        VendorResult<FalResult> result = NANO_BANANA.equals(modelKey)
                ? queued(request, facts, format) : sync(request, facts);
        return switch (result) {
            case VendorResult.Failed<FalResult> failed -> failure(failed.failure());
            case VendorResult.Ok<FalResult> ok -> images(ok.value(), format, facts);
        };
    }

    private VendorResult<FalResult> queued(ImageRequest request, ImageModelFacts facts, String format) {
        boolean edit = !request.referenceImages().isEmpty();
        ObjectNode body = baseBody(request, facts);
        body.put("output_format", format);
        if (edit) {
            ArrayNode urls = body.putArray("image_urls");
            for (ReferenceImage reference : request.referenceImages()) {
                urls.add("data:" + reference.mediaType() + ";base64,"
                        + Base64.getEncoder().encodeToString(reference.bytes()));
            }
        }
        String endpoint = edit ? NANO_BANANA_EDIT_ENDPOINT : NANO_BANANA_ENDPOINT;
        return client.submit(endpoint, body.toString())
                .flatMap(job -> client.poll(job, pollInterval, deadline))
                .flatMap(client::result);
    }

    private VendorResult<FalResult> sync(ImageRequest request, ImageModelFacts facts) {
        return client.run(IMAGEN_4_ENDPOINT, baseBody(request, facts).toString(), syncDeadline);
    }

    /** {@code prompt}, {@code aspect_ratio} and {@code num_images}, the fields both endpoints take. */
    private static ObjectNode baseBody(ImageRequest request, ImageModelFacts facts) {
        ObjectNode body = JSON.createObjectNode();
        body.put("prompt", request.prompt());
        body.put("aspect_ratio", textOrDefault(request.aspectRatio(), facts.aspectRatio(), FALLBACK_ASPECT));
        body.put("num_images", request.count() != null ? request.count() : Math.max(1, facts.defaultCount()));
        return body;
    }

    private ImageOutcome images(FalResult result, String format, ImageModelFacts facts) {
        JsonNode listed = result.body().path("images");
        if (!listed.isArray() || listed.isEmpty()) {
            return new ImageOutcome.Failed(Reason.NO_RESULT, null, "fal finished without an image");
        }
        int limit = Math.max(1, facts.maxCount());
        List<GeneratedImage> images = new ArrayList<>();
        for (JsonNode entry : listed) {
            if (images.size() == limit) {
                break;
            }
            String url = entry.path("url").asString("");
            if (url.isBlank()) {
                return new ImageOutcome.Failed(Reason.VENDOR_REJECTED, null, "fal listed an image without a URL");
            }
            VendorResult<VendorResponse> download = http.send(
                    VendorCall.get(url, imageHosts, DOWNLOAD_DEADLINE).maxBodyBytes(VendorCall.IMAGE_BODY_CAP));
            if (download instanceof VendorResult.Failed<VendorResponse> failed) {
                return failure(failed.failure());
            }
            VendorResponse response = ((VendorResult.Ok<VendorResponse>) download).value();
            images.add(new GeneratedImage(response.body(), mediaType(entry, response, format)));
        }
        return new ImageOutcome.Generated(images);
    }

    /** What fal named, else what the file host sent, else the format that was asked for. */
    private static String mediaType(JsonNode entry, VendorResponse response, String format) {
        Optional<String> named = imageType(entry.path("content_type").asString(""));
        if (named.isPresent()) {
            return named.get();
        }
        Optional<String> sent = imageType(response.header("content-type").orElse(""));
        return sent.orElse("image/" + format);
    }

    private static Optional<String> imageType(String value) {
        String type = value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return type.startsWith("image/") && type.length() > "image/".length() ? Optional.of(type) : Optional.empty();
    }

    private static String textOrDefault(String given, Optional<Choice> choice, String fallback) {
        if (given != null && !given.isBlank()) {
            return given;
        }
        return choice.flatMap(Choice::defaultValue).orElse(fallback);
    }

    private static ImageOutcome failure(VendorFailure failure) {
        String code = failure.vendorCode().isEmpty() ? ""
                : " (code " + VendorRedaction.excerpt(failure.vendorCode(), CODE_CHARS, List.of()) + ")";
        String detail = failure.detail() + code;
        return new ImageOutcome.Failed(Reason.valueOf(failure.reason().name()),
                failure.vendorStatus().isEmpty() ? null : failure.vendorStatus(), detail.isEmpty() ? null : detail);
    }
}

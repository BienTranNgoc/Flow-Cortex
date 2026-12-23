package com.flowcortex.llm.image.selfhost;

import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageModelFacts.Choice;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.vendor.VendorCall;
import com.flowcortex.llm.vendor.VendorCall.Classified;
import com.flowcortex.llm.vendor.VendorFailure;
import com.flowcortex.llm.vendor.VendorHttp;
import com.flowcortex.llm.vendor.VendorResponse;
import com.flowcortex.llm.vendor.VendorResult;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code flux-schnell} on a self-hosted server that speaks {@code POST /v1/images/generations} (the OpenAI image
 * shape, answering {@code b64_json} PNGs). The base URL must be {@code https}, or {@code http} only for an internal
 * host (localhost, a loopback address or a single-label compose name), and its exact host is the only host a call
 * may reach. A bad or missing URL leaves the adapter unconfigured: no request is ever sent. Logs one line per call
 * (model, outcome, latency); never a prompt or a URL.
 */
public final class SelfhostImageAdapter implements ImageModelAdapter {

    public static final String FLUX_SCHNELL = "flux-schnell";

    static final List<String> MODEL_KEYS = List.of(FLUX_SCHNELL);

    private static final Logger LOG = LoggerFactory.getLogger(SelfhostImageAdapter.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String PATH = "/v1/images/generations";

    private static final String FALLBACK_ASPECT = "1:1";

    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    /** Four 1344x768 PNGs in base64 stay well under this; the shared image cap (10 MiB) would not hold them. */
    private static final long BODY_CAP = 48L * 1024 * 1024;

    private static final Map<String, String> SIZES = Map.of("1:1", "1024x1024", "16:9", "1344x768",
            "9:16", "768x1344", "4:3", "1152x896", "3:4", "896x1152");

    /** A usable base URL: no trailing slash, its host lower-cased, and whether it travels over plain http. */
    record Endpoint(String baseUrl, String host, boolean plainHttp) {
    }

    private final Optional<Endpoint> endpoint;

    private final VendorHttp http;

    private final Duration timeout;

    public SelfhostImageAdapter(String baseUrl, Duration timeout) {
        this(baseUrl, null, timeout);
    }

    /** {@code http} is only for tests that need another scheme policy; {@code null} derives it from the URL. */
    SelfhostImageAdapter(String baseUrl, VendorHttp http, Duration timeout) {
        this.endpoint = parse(baseUrl);
        this.http = http != null ? http
                : endpoint.map(Endpoint::plainHttp).orElse(false)
                        ? new VendorHttp(Set.of("https", "http"), Thread::sleep) : new VendorHttp();
        this.timeout = timeout;
    }

    /** The endpoint a base URL allows, or empty when it is blank, malformed, or plain http to an outside host. */
    static Optional<Endpoint> parse(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(baseUrl.strip());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty() || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return Optional.empty();
        }
        boolean https = scheme.equals("https");
        if (!https && !(scheme.equals("http") && internal(host))) {
            return Optional.empty();
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", "");
        String authority = uri.getRawAuthority().toLowerCase(Locale.ROOT);
        return Optional.of(new Endpoint(scheme + "://" + authority + path, host, !https));
    }

    private static boolean internal(String host) {
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]")
                || (!host.contains(".") && !host.contains(":"));
    }

    @Override
    public String providerKey() {
        return SelfhostImageRegisteredProvider.KEY;
    }

    @Override
    public Set<String> modelKeys() {
        return Set.copyOf(MODEL_KEYS);
    }

    @Override
    public ImageOutcome generate(String modelKey, ImageRequest request, ImageModelFacts facts) {
        if (!MODEL_KEYS.contains(modelKey)) {
            return new Failed(Reason.INVALID_REQUEST, null, "not a self-hosted model: " + modelKey);
        }
        if (endpoint.isEmpty()) {
            return new Failed(Reason.NOT_CONFIGURED, null,
                    SelfhostImageRegisteredProvider.BASE_URL_SETTING + " is not set or not allowed");
        }
        int count = request.count() != null ? request.count() : Math.max(1, facts.defaultCount());
        VendorCall call = VendorCall.post(endpoint.get().baseUrl() + PATH, List.of(endpoint.get().host()), timeout,
                        "application/json", body(modelKey, request, facts, count))
                .header("ngrok-skip-browser-warning", "true")
                .attempts(1)
                .maxBodyBytes(BODY_CAP)
                // The server has one route, so a 404 is the tunnel's own "endpoint offline" page (ngrok ERR_NGROK_3200).
                .errorClassifier((status, body) -> switch (status) {
                    case 401, 403 -> Optional.of(new Classified(VendorFailure.Reason.VENDOR_REJECTED, ""));
                    case 404 -> Optional.of(new Classified(VendorFailure.Reason.VENDOR_UNAVAILABLE, ""));
                    default -> Optional.empty();
                });
        long started = System.nanoTime();
        ImageOutcome outcome = switch (http.send(call)) {
            case VendorResult.Failed<VendorResponse> failed -> failure(failed.failure());
            case VendorResult.Ok<VendorResponse> ok -> images(ok.value(), count);
        };
        LOG.info("selfhost image call: model={} outcome={} latencyMs={}", modelKey,
                outcome instanceof Generated ? "generated" : ((Failed) outcome).reason(),
                (System.nanoTime() - started) / 1_000_000);
        return outcome;
    }

    private static byte[] body(String modelKey, ImageRequest request, ImageModelFacts facts, int count) {
        String aspect = request.aspectRatio() != null && !request.aspectRatio().isBlank() ? request.aspectRatio()
                : facts.aspectRatio().flatMap(Choice::defaultValue).orElse(FALLBACK_ASPECT);
        ObjectNode body = JSON.createObjectNode();
        body.put("model", modelKey);
        body.put("prompt", request.prompt());
        body.put("n", count);
        body.put("size", SIZES.getOrDefault(aspect, SIZES.get(FALLBACK_ASPECT)));
        if (request.seed() != null) {
            body.put("seed", request.seed());
        }
        body.put("response_format", "b64_json");
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static ImageOutcome images(VendorResponse response, int count) {
        JsonNode data;
        try {
            data = JSON.readTree(response.body()).path("data");
        } catch (JacksonException e) {
            return noResult("the image server answered something that is not JSON");
        }
        if (!data.isArray() || data.isEmpty()) {
            return noResult("the image server answered without an image");
        }
        List<GeneratedImage> images = new ArrayList<>();
        for (JsonNode entry : data) {
            if (images.size() == count) {
                break;
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(entry.path("b64_json").asString(""));
            } catch (IllegalArgumentException e) {
                return noResult("an image entry is not valid base64");
            }
            if (!isPng(bytes)) {
                return noResult("an image entry is not a PNG");
            }
            images.add(new GeneratedImage(bytes, "image/png"));
        }
        return new Generated(images);
    }

    private static boolean isPng(byte[] bytes) {
        if (bytes.length <= PNG_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < PNG_MAGIC.length; i++) {
            if (bytes[i] != PNG_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    private static Failed noResult(String detail) {
        return new Failed(Reason.NO_RESULT, null, detail);
    }

    private static Failed failure(VendorFailure failure) {
        return new Failed(Reason.valueOf(failure.reason().name()),
                failure.vendorStatus().isEmpty() ? null : failure.vendorStatus(),
                failure.detail().isEmpty() ? null : failure.detail());
    }
}

package com.flowcortex.llm.image.ideogram;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.vendor.VendorHttp;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The Ideogram adapter against a local stand-in for the API and the image host, over real HTTP. */
@ExtendWith(OutputCaptureExtension.class)
class IdeogramAdapterTest {

    private static final String KEY = "ideogram-test-key-4f81c2";

    private static final byte[] PNG_ONE = {(byte) 0x89, 'P', 'N', 'G', 1};

    private static final byte[] PNG_TWO = {(byte) 0x89, 'P', 'N', 'G', 2};

    private static final byte[] REFERENCE = {(byte) 0xFF, (byte) 0xD8, 9, 9, 9};

    private record Seen(String method, String path, String apiKey, String contentType, byte[] body) {

        String text() {
            return new String(body, StandardCharsets.ISO_8859_1);
        }
    }

    private final List<Seen> seen = new CopyOnWriteArrayList<>();

    private HttpServer server;

    private String apiResponse;

    private int apiStatus = 200;

    private int imageStatus = 200;

    private IdeogramAdapter adapter;

    private ImageModelFacts facts;

    @BeforeEach
    void startServer() throws IOException {
        facts = ImageModelFacts.forModel("ideogram-v3-turbo").orElseThrow();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", this::handle);
        server.start();
        apiResponse = answer(true, 2);
        adapter = adapterWith(KEY, List.of("127.0.0.1"));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private IdeogramAdapter adapterWith(String key, List<String> hosts) {
        return new IdeogramAdapter(key, new VendorHttp(Set.of("http"), wait -> { }), Duration.ofSeconds(5),
                "http://127.0.0.1:" + server.getAddress().getPort(), hosts);
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] request = exchange.getRequestBody().readAllBytes();
        String path = exchange.getRequestURI().getPath();
        seen.add(new Seen(exchange.getRequestMethod(), path, exchange.getRequestHeaders().getFirst("Api-Key"),
                exchange.getRequestHeaders().getFirst("Content-Type"), request));
        byte[] out;
        int status;
        if (path.startsWith("/v1/")) {
            out = apiResponse.getBytes(StandardCharsets.UTF_8);
            status = apiStatus;
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        } else {
            out = path.endsWith("/2.png") ? PNG_TWO : PNG_ONE;
            status = imageStatus;
            exchange.getResponseHeaders().add("Content-Type", "image/png");
        }
        exchange.sendResponseHeaders(status, out.length);
        exchange.getResponseBody().write(out);
        exchange.close();
    }

    private String imageUrl(int n) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/img/" + n + ".png?sig=secret-sig";
    }

    private String answer(boolean safe, int count) {
        StringBuilder items = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            items.append(i > 1 ? "," : "").append("{\"is_image_safe\":").append(safe).append(",\"url\":\"")
                    .append(imageUrl(i)).append("\",\"seed\":7,\"resolution\":\"1024x1024\"}");
        }
        return "{\"created\":\"2026-11-27T00:00:00Z\",\"data\":[" + items + "]}";
    }

    private ImageRequest request(String aspect, Integer count, List<ReferenceImage> refs, Long seed, String style,
            String magic, String negative, Integer weight) {
        return new ImageRequest("a red cup", aspect, count, null, refs, seed, style, magic, negative, weight);
    }

    private ImageOutcome generate(ImageRequest request) {
        return adapter.generate("ideogram-v3-turbo", request, facts);
    }

    private static Map<String, String> textFields(Seen call) {
        String type = call.contentType();
        Matcher boundary = Pattern.compile("boundary=(\\S+)").matcher(type);
        assertThat(boundary.find()).as("multipart boundary in %s", type).isTrue();
        Map<String, String> fields = new LinkedHashMap<>();
        Matcher part = Pattern.compile("--" + Pattern.quote(boundary.group(1))
                + "\\r\\nContent-Disposition: form-data; name=\"([a-z_]+)\"\\r\\n\\r\\n(.*?)\\r\\n", Pattern.DOTALL)
                .matcher(call.text());
        while (part.find()) {
            fields.put(part.group(1), part.group(2));
        }
        return fields;
    }

    private List<Seen> downloads() {
        return seen.stream().filter(call -> call.path().startsWith("/img/")).toList();
    }

    @Test
    void aGenerateIsMultipartToTheGenerateEndpointWithTheApiKeyHeader() {
        ImageOutcome outcome = generate(request(null, null, null, null, null, null, null, null));

        assertThat(outcome).isInstanceOf(Generated.class);
        Seen call = seen.get(0);
        assertThat(call.method()).isEqualTo("POST");
        assertThat(call.path()).isEqualTo("/v1/ideogram-v3/generate");
        assertThat(call.apiKey()).isEqualTo(KEY);
        assertThat(call.contentType()).startsWith("multipart/form-data; boundary=");
        assertThat(textFields(call)).containsEntry("prompt", "a red cup").doesNotContainKeys("image", "image_weight");
        assertThat(call.text()).doesNotContain("name=\"image\"");
    }

    @Test
    void theRequestFieldsAreMappedAndAnUnsetOneFallsBackToTheModelDefault() {
        generate(request("16:9", 3, null, 42L, "vector", "ON", "blurry", null));
        generate(request(null, null, null, null, null, null, null, null));

        assertThat(textFields(seen.get(0))).containsEntry("aspect_ratio", "16x9").containsEntry("num_images", "3")
                .containsEntry("style_type", "DESIGN").containsEntry("magic_prompt", "ON")
                .containsEntry("seed", "42").containsEntry("negative_prompt", "blurry");
        Seen defaults = seen.stream().filter(call -> call.path().startsWith("/v1/")).skip(1).findFirst().orElseThrow();
        assertThat(textFields(defaults)).containsEntry("aspect_ratio", "1x1").containsEntry("num_images", "1")
                .doesNotContainKeys("style_type", "magic_prompt", "seed", "negative_prompt");
    }

    @Test
    void everyStyleMapsToItsIdeogramStyleType() {
        Map<String, String> expected = Map.of("auto", "AUTO", "photoreal", "REALISTIC", "illustration", "GENERAL",
                "vector", "DESIGN", "graphic_design", "DESIGN");
        expected.forEach((style, wire) -> {
            seen.clear();
            generate(request(null, null, null, null, style, null, null, null));
            assertThat(textFields(seen.get(0))).as(style).containsEntry("style_type", wire);
        });
    }

    @Test
    void aBlankNegativePromptIsNotSent() {
        generate(request(null, null, null, null, null, null, "  ", null));

        assertThat(textFields(seen.get(0))).doesNotContainKey("negative_prompt");
    }

    @Test
    void aBlankAspectStyleOrMagicPromptIsUnsetAndTakesTheModelDefault() {
        generate(request(" ", null, null, null, "", " ", null, null));

        assertThat(textFields(seen.get(0))).containsEntry("aspect_ratio", "1x1")
                .doesNotContainKeys("style_type", "magic_prompt");
    }

    @Test
    void oneReferenceImageGoesToRemixAsAnImagePartWithTheImageWeight() {
        generate(request(null, null, List.of(new ReferenceImage(REFERENCE, "image/jpeg")), null, null, null, "blurry",
                60));

        Seen call = seen.get(0);
        assertThat(call.path()).isEqualTo("/v1/ideogram-v3/remix");
        assertThat(call.apiKey()).isEqualTo(KEY);
        assertThat(textFields(call)).containsEntry("image_weight", "60").containsEntry("negative_prompt", "blurry");
        assertThat(call.text()).contains("name=\"image\"; filename=\"reference.jpeg\"")
                .contains("Content-Type: image/jpeg")
                .contains(new String(REFERENCE, StandardCharsets.ISO_8859_1));
    }

    @Test
    void theImageWeightIsNeverSentOnAGenerate() {
        generate(request(null, null, null, null, null, null, null, 60));

        assertThat(seen.get(0).path()).isEqualTo("/v1/ideogram-v3/generate");
        assertThat(textFields(seen.get(0))).doesNotContainKey("image_weight");
    }

    @Test
    void eachResultUrlIsDownloadedInsideTheCallAndReturnedAsPng() {
        ImageOutcome outcome = generate(request(null, 2, null, null, null, null, null, null));

        assertThat(downloads()).extracting(Seen::path).containsExactly("/img/1.png", "/img/2.png");
        assertThat(downloads()).allSatisfy(call -> assertThat(call.apiKey()).isNull());
        assertThat(outcome).isInstanceOfSatisfying(Generated.class, generated -> {
            assertThat(generated.images()).extracting(image -> image.mediaType()).containsOnly("image/png");
            assertThat(generated.images().get(0).bytes()).isEqualTo(PNG_ONE);
            assertThat(generated.images().get(1).bytes()).isEqualTo(PNG_TWO);
        });
    }

    @Test
    void anUnsafeImageIsContentRefusedAndNothingIsDownloaded() {
        apiResponse = answer(false, 1);

        ImageOutcome outcome = generate(request(null, null, null, null, null, null, null, null));

        assertThat(outcome).isInstanceOfSatisfying(Failed.class,
                failed -> assertThat(failed.reason()).isEqualTo(Reason.CONTENT_REFUSED));
        assertThat(downloads()).isEmpty();
    }

    @Test
    void anUnsafeImageAmongSafeOnesRefusesTheWholeResult() {
        apiResponse = "{\"data\":[{\"is_image_safe\":true,\"url\":\"" + imageUrl(1)
                + "\"},{\"is_image_safe\":false,\"url\":null}]}";

        ImageOutcome outcome = generate(request(null, 2, null, null, null, null, null, null));

        assertThat(outcome).isInstanceOfSatisfying(Failed.class,
                failed -> assertThat(failed.reason()).isEqualTo(Reason.CONTENT_REFUSED));
        assertThat(downloads()).isEmpty();
    }

    @Test
    void anHttp422IsContentRefusedAndIsNotRetried() {
        apiStatus = 422;
        apiResponse = "{\"error\":\"prompt rejected\"}";

        ImageOutcome outcome = generate(request(null, null, null, null, null, null, null, null));

        assertThat(outcome).isInstanceOfSatisfying(Failed.class, failed -> {
            assertThat(failed.reason()).isEqualTo(Reason.CONTENT_REFUSED);
            assertThat(failed.vendorStatus()).isEqualTo("422");
        });
        assertThat(seen).hasSize(1);
    }

    @Test
    void theOtherVendorStatusesKeepTheirDefaultMapping() {
        apiStatus = 429;
        apiResponse = "{}";
        assertThat(generate(request(null, null, null, null, null, null, null, null))).isInstanceOfSatisfying(
                Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.RATE_LIMITED));

        apiStatus = 400;
        assertThat(generate(request(null, null, null, null, null, null, null, null))).isInstanceOfSatisfying(
                Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.VENDOR_REJECTED));
    }

    @Test
    void anAnswerWithNoImageIsNoResult() {
        apiResponse = "{\"data\":[]}";

        assertThat(generate(request(null, null, null, null, null, null, null, null))).isInstanceOfSatisfying(
                Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.NO_RESULT));
    }

    @Test
    void anAnswerThatIsNotTheDocumentedShapeIsRejectedWithoutEchoingIt() {
        apiResponse = "<html>secret-body-text</html>";

        assertThat(generate(request(null, null, null, null, null, null, null, null))).isInstanceOfSatisfying(
                Failed.class, failed -> {
                    assertThat(failed.reason()).isEqualTo(Reason.VENDOR_REJECTED);
                    assertThat(failed.detail()).doesNotContain("secret-body-text");
                });
    }

    @Test
    void aResultUrlOnAnUndeclaredHostIsRejectedWithoutADownload() {
        apiResponse = "{\"data\":[{\"is_image_safe\":true,\"url\":\"http://localhost:"
                + server.getAddress().getPort() + "/img/1.png\"}]}";

        ImageOutcome outcome = generate(request(null, null, null, null, null, null, null, null));

        assertThat(outcome).isInstanceOfSatisfying(Failed.class,
                failed -> assertThat(failed.reason()).isEqualTo(Reason.VENDOR_REJECTED));
        assertThat(downloads()).isEmpty();
    }

    @Test
    void aFailedDownloadFailsTheWholeCall() {
        imageStatus = 404;

        assertThat(generate(request(null, 2, null, null, null, null, null, null))).isInstanceOfSatisfying(Failed.class,
                failed -> assertThat(failed.reason()).isEqualTo(Reason.VENDOR_REJECTED));
    }

    @Test
    void aBlankKeyIsNotConfiguredWithoutARequest() {
        adapter = adapterWith(" ", List.of("127.0.0.1"));

        assertThat(generate(request(null, null, null, null, null, null, null, null))).isInstanceOfSatisfying(
                Failed.class, failed -> assertThat(failed.reason()).isEqualTo(Reason.NOT_CONFIGURED));
        assertThat(seen).isEmpty();
    }

    @Test
    void anUnknownModelKeyIsInvalidWithoutARequest() {
        assertThat(adapter.generate("nano-banana", request(null, null, null, null, null, null, null, null), facts))
                .isInstanceOfSatisfying(Failed.class,
                        failed -> assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST));
        assertThat(seen).isEmpty();
    }

    @Test
    void eachModelKeySendsItsRenderingSpeed() {
        Map<String, String> expected = Map.of("ideogram-v3-turbo", "TURBO", "ideogram-v3-default", "DEFAULT",
                "ideogram-v3-quality", "QUALITY");
        expected.forEach((modelKey, speed) -> {
            seen.clear();
            ImageOutcome outcome = adapter.generate(modelKey, request(null, null, null, null, null, null, null, null),
                    facts);
            assertThat(outcome).as(modelKey).isInstanceOf(Generated.class);
            assertThat(textFields(seen.get(0))).as(modelKey).containsEntry("rendering_speed", speed);
        });
    }

    @Test
    void theBareIdeogramKeyIsNotAModelKeyAndSendsNothing() {
        assertThat(adapter.generate("ideogram", request(null, null, null, null, null, null, null, null), facts))
                .isInstanceOfSatisfying(Failed.class,
                        failed -> assertThat(failed.reason()).isEqualTo(Reason.INVALID_REQUEST));
        assertThat(seen).isEmpty();
    }

    @Test
    void theKeyNeverReachesTheFailureDetailOrTheLog(CapturedOutput output) {
        apiStatus = 401;
        apiResponse = "{\"error\":\"bad key " + KEY + " at " + imageUrl(1) + "\"}";

        ImageOutcome outcome = generate(request(null, null, null, null, null, null, null, null));

        assertThat(outcome).isInstanceOfSatisfying(Failed.class, failed -> {
            assertThat(failed.reason()).isEqualTo(Reason.NOT_CONFIGURED);
            assertThat(failed.detail()).doesNotContain(KEY).doesNotContain("secret-sig");
            assertThat(failed.vendorStatus()).isEqualTo("401");
        });
        assertThat(output.getAll()).doesNotContain(KEY).doesNotContain("secret-sig");
    }

    @Test
    void coversNullKeyNonArrayDataBlankUrlReferenceFallbackAndMetadata() {
        IdeogramAdapter prod = new IdeogramAdapter(null, new VendorHttp(Set.of("http"), wait -> { }),
                Duration.ofSeconds(5));
        assertThat(prod.providerKey()).isEqualTo("ideogram");
        assertThat(prod.modelKeys()).contains("ideogram-v3-turbo");
        assertThat(prod.generate("ideogram-v3-turbo", request(null, null, null, null, null, null, null, null), facts))
                .isInstanceOfSatisfying(Failed.class, f -> assertThat(f.reason()).isEqualTo(Reason.NOT_CONFIGURED));

        apiResponse = "{\"data\":\"not-an-array\"}";
        assertThat(generate(request(null, null, null, null, null, null, null, null)))
                .isInstanceOfSatisfying(Failed.class, f -> assertThat(f.reason()).isEqualTo(Reason.VENDOR_REJECTED));

        apiResponse = "{\"data\":[{\"is_image_safe\":true,\"url\":\"   \"}]}";
        assertThat(generate(request(null, null, null, null, null, null, null, null)))
                .isInstanceOfSatisfying(Failed.class, f -> assertThat(f.reason()).isEqualTo(Reason.NO_RESULT));

        apiResponse = answer(true, 1);
        generate(request(null, null, List.of(new ReferenceImage(REFERENCE, "application/pdf")),
                null, null, null, null, null));
        assertThat(seen.get(seen.size() - 2).text()).contains("filename=\"reference.png\"")
                .contains("Content-Type: application/octet-stream");
    }
}

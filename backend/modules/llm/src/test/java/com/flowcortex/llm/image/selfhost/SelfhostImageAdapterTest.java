package com.flowcortex.llm.image.selfhost;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.vendor.VendorHttp;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The self-hosted image adapter against a local stand-in for the image server, over real HTTP. */
class SelfhostImageAdapterTest {

    private static final byte[] PNG_ONE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1};

    private static final byte[] PNG_TWO = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 2};

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Seen(String method, String path, String contentType, String skipWarning, String body) {
    }

    private final List<Seen> seen = new CopyOnWriteArrayList<>();

    private HttpServer server;

    private int status = 200;

    private String answer;

    private long delayMillis;

    private ImageModelFacts facts;

    @BeforeEach
    void startServer() throws IOException {
        facts = ImageModelFacts.forModel("flux-schnell").orElseThrow();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", this::handle);
        server.start();
        answer = body(PNG_ONE, PNG_TWO);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static String body(byte[]... images) {
        StringBuilder data = new StringBuilder();
        for (byte[] image : images) {
            data.append(data.isEmpty() ? "" : ",").append("{\"b64_json\":\"")
                    .append(Base64.getEncoder().encodeToString(image)).append("\"}");
        }
        return "{\"created\":1,\"data\":[" + data + "]}";
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] request = exchange.getRequestBody().readAllBytes();
        seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("ngrok-skip-browser-warning"),
                new String(request, StandardCharsets.UTF_8)));
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] out = answer.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, out.length);
        exchange.getResponseBody().write(out);
        exchange.close();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private SelfhostImageAdapter adapter(String baseUrl, Duration timeout) {
        return new SelfhostImageAdapter(baseUrl, new VendorHttp(Set.of("https", "http"), wait -> { }), timeout);
    }

    private ImageOutcome generate(ImageRequest request) {
        return adapter(baseUrl(), Duration.ofSeconds(5)).generate("flux-schnell", request, facts);
    }

    private static ImageRequest request(String aspect, Integer count, Long seed) {
        return new ImageRequest("a red cup", aspect, count, null, null, seed, null, null, null, null);
    }

    private static Reason reasonOf(ImageOutcome outcome) {
        assertThat(outcome).isInstanceOf(Failed.class);
        return ((Failed) outcome).reason();
    }

    @Test
    void aGenerationPostsTheOpenAiShapeAndReturnsEveryPngInOrder() throws Exception {
        ImageOutcome outcome = generate(request("16:9", 2, 7L));

        assertThat(outcome).isInstanceOfSatisfying(Generated.class, generated -> {
            assertThat(generated.images()).extracting(image -> image.mediaType()).containsOnly("image/png");
            assertThat(generated.images().get(0).bytes()).isEqualTo(PNG_ONE);
            assertThat(generated.images().get(1).bytes()).isEqualTo(PNG_TWO);
        });
        assertThat(seen).hasSize(1);
        Seen call = seen.get(0);
        assertThat(call.method()).isEqualTo("POST");
        assertThat(call.path()).isEqualTo("/v1/images/generations");
        assertThat(call.contentType()).startsWith("application/json");
        assertThat(call.skipWarning()).isEqualTo("true");
        JsonNode sent = JSON.readTree(call.body());
        assertThat(sent.get("model").asString()).isEqualTo("flux-schnell");
        assertThat(sent.get("prompt").asString()).isEqualTo("a red cup");
        assertThat(sent.get("n").asInt()).isEqualTo(2);
        assertThat(sent.get("size").asString()).isEqualTo("1344x768");
        assertThat(sent.get("seed").asLong()).isEqualTo(7L);
        assertThat(sent.get("response_format").asString()).isEqualTo("b64_json");
    }

    @Test
    void everyAspectRatioMapsToItsSize() throws Exception {
        java.util.Map<String, String> sizes = java.util.Map.of("1:1", "1024x1024", "16:9", "1344x768",
                "9:16", "768x1344", "4:3", "1152x896", "3:4", "896x1152");
        for (var entry : sizes.entrySet()) {
            seen.clear();
            generate(request(entry.getKey(), 1, null));
            assertThat(JSON.readTree(seen.get(0).body()).get("size").asString()).as(entry.getKey())
                    .isEqualTo(entry.getValue());
        }
    }

    @Test
    void unsetAspectCountAndSeedTakeTheFactsDefaultsAndNoSeedIsSent() throws Exception {
        generate(request(null, null, null));

        JsonNode sent = JSON.readTree(seen.get(0).body());
        assertThat(sent.get("size").asString()).isEqualTo("1024x1024");
        assertThat(sent.get("n").asInt()).isEqualTo(1);
        assertThat(sent.has("seed")).isFalse();
    }

    @Test
    void aTrailingSlashOnTheBaseUrlIsHarmless() {
        ImageOutcome outcome = adapter(baseUrl() + "/", Duration.ofSeconds(5))
                .generate("flux-schnell", request(null, 1, null), facts);

        assertThat(outcome).isInstanceOf(Generated.class);
        assertThat(seen.get(0).path()).isEqualTo("/v1/images/generations");
    }

    @Test
    void a400IsRejected() {
        status = 400;
        answer = "{\"error\":\"size must be one of\"}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void a403IsRejectedNotMissingConfiguration() {
        status = 403;
        answer = "{}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void a429IsRateLimited() {
        status = 429;
        answer = "{}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.RATE_LIMITED);
    }

    @Test
    void a503IsUnavailableAndIsNotRetried() {
        status = 503;
        answer = "{\"error\":\"model is loading\"}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(seen).hasSize(1);
    }

    @Test
    void aRefusedConnectionIsUnavailable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 0, java.net.InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        ImageOutcome outcome = adapter("http://127.0.0.1:" + closedPort, Duration.ofSeconds(5))
                .generate("flux-schnell", request(null, 1, null), facts);

        assertThat(reasonOf(outcome)).isEqualTo(Reason.VENDOR_UNAVAILABLE);
    }

    @Test
    void aSlowServerTimesOut() {
        delayMillis = 1500;

        ImageOutcome outcome = adapter(baseUrl(), Duration.ofMillis(300))
                .generate("flux-schnell", request(null, 1, null), facts);

        assertThat(reasonOf(outcome)).isEqualTo(Reason.TIMEOUT);
    }

    @Test
    void aBodyWithoutDataHasNoResult() {
        answer = "{\"created\":1}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.NO_RESULT);
    }

    @Test
    void anEmptyDataListHasNoResult() {
        answer = "{\"data\":[]}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.NO_RESULT);
    }

    @Test
    void aBodyThatIsNotJsonHasNoResult() {
        answer = "<html>not an image answer</html>";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.NO_RESULT);
    }

    @Test
    void aNgrokOfflinePageAnswering404IsUnavailable() {
        status = 404;
        answer = "<html><body>ERR_NGROK_3200 The endpoint your-name.ngrok-free.app is offline.</body></html>";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(seen).hasSize(1);
    }

    @Test
    void anEntryThatIsNotAPngHasNoResult() {
        answer = body(PNG_ONE, new byte[] {1, 2, 3, 4, 5});

        assertThat(reasonOf(generate(request(null, 2, null)))).isEqualTo(Reason.NO_RESULT);
    }

    @Test
    void anEntryThatIsNotBase64HasNoResult() {
        answer = "{\"data\":[{\"b64_json\":\"@@not base64@@\"}]}";

        assertThat(reasonOf(generate(request(null, 1, null)))).isEqualTo(Reason.NO_RESULT);
    }

    @Test
    void moreImagesThanAskedAreCutToTheCount() {
        answer = body(PNG_ONE, PNG_TWO);

        assertThat(generate(request(null, 1, null))).isInstanceOfSatisfying(Generated.class,
                generated -> assertThat(generated.images()).hasSize(1));
    }

    @Test
    void anOutsideHostOverPlainHttpIsRefusedAndNoRequestLeaves() {
        for (String url : List.of("http://example.com", "http://images.example.com:8000", "http://10.0.0.5:8000",
                "http://localhost.evil.com")) {
            ImageOutcome outcome = adapter(url, Duration.ofSeconds(5))
                    .generate("flux-schnell", request(null, 1, null), facts);

            assertThat(reasonOf(outcome)).as(url).isEqualTo(Reason.NOT_CONFIGURED);
        }
        assertThat(seen).isEmpty();
    }

    @Test
    void aBlankOrInvalidBaseUrlIsNotConfigured() {
        for (String url : new String[] {null, "", "  ", "not a url", "ftp://host", "https://", "https://user@host"}) {
            ImageOutcome outcome = adapter(url, Duration.ofSeconds(5))
                    .generate("flux-schnell", request(null, 1, null), facts);

            assertThat(reasonOf(outcome)).as(String.valueOf(url)).isEqualTo(Reason.NOT_CONFIGURED);
        }
    }

    @Test
    void aForeignModelKeyIsInvalid() {
        ImageOutcome outcome = adapter(baseUrl(), Duration.ofSeconds(5))
                .generate("nano-banana", request(null, 1, null), facts);

        assertThat(reasonOf(outcome)).isEqualTo(Reason.INVALID_REQUEST);
        assertThat(seen).isEmpty();
    }

    @Test
    void theAdapterServesOnlyFluxSchnellUnderTheSelfhostKey() {
        SelfhostImageAdapter adapter = adapter(baseUrl(), Duration.ofSeconds(5));

        assertThat(adapter.providerKey()).isEqualTo("selfhost-image");
        assertThat(adapter.modelKeys()).containsExactly("flux-schnell");
    }

    @Test
    void theEndpointRuleAcceptsHttpsAnywhereAndHttpOnlyForInternalHosts() {
        for (String url : List.of("https://abc.ngrok-free.app", "https://abc.ngrok-free.app/", "http://localhost:8000",
                "http://127.0.0.1:8000", "http://image-server:8000", "http://[::1]:8000")) {
            assertThat(SelfhostImageAdapter.parse(url)).as(url).isPresent();
        }
        for (String url : List.of("http://abc.ngrok-free.app", "http://example.com", "", "x")) {
            assertThat(SelfhostImageAdapter.parse(url)).as(url).isEmpty();
        }
        assertThat(SelfhostImageAdapter.parse("https://Abc.ngrok-free.app/").orElseThrow().host())
                .isEqualTo("abc.ngrok-free.app");
    }
}

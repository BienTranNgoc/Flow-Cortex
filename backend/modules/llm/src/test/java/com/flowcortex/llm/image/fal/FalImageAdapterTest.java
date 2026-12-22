package com.flowcortex.llm.image.fal;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.vendor.FalClient;
import com.flowcortex.llm.vendor.FalClient.Settings;
import com.flowcortex.llm.vendor.VendorHttp;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The fal image adapter against a local stand-in for fal's queue, sync endpoint and file host. */
@ExtendWith(OutputCaptureExtension.class)
class FalImageAdapterTest {

    private static final String API_KEY = "fal-test-key-0123456789";

    private static final Duration POLL = Duration.ofSeconds(3);

    private static final Duration DEADLINE = Duration.ofSeconds(600);

    private static final byte[] FIRST = {1, 2, 3, 4};

    private static final byte[] SECOND = {9, 8, 7};

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Reply(int status, byte[] body, Map<String, String> headers) {

        static Reply of(int status, String body) {
            return new Reply(status, body.getBytes(StandardCharsets.UTF_8), Map.of());
        }

        static Reply bytes(byte[] body) {
            return new Reply(200, body, Map.of());
        }
    }

    /** A manual clock; the sleeper moves it, so a 600 s poll takes no real time. */
    private static final class ManualClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }
    }

    private HttpServer server;

    private final Map<String, IntFunction<Reply>> routes = new ConcurrentHashMap<>();

    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();

    private final List<String> seenAuthorization = new CopyOnWriteArrayList<>();

    private final Map<String, String> seenBodies = new ConcurrentHashMap<>();

    private final CountDownLatch release = new CountDownLatch(1);

    private final ManualClock clock = new ManualClock();

    private final List<Duration> waits = new ArrayList<>();

    private String base;

    private VendorHttp http;

    private FalImageAdapter adapter;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            int hit = hits.computeIfAbsent(route, key -> new AtomicInteger()).incrementAndGet();
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            seenAuthorization.add(route + "|" + (authorization == null ? "" : authorization));
            seenBodies.put(route, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            IntFunction<Reply> script = routes.get(route);
            if (script == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            Reply reply = script.apply(hit);
            if (reply == null) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            reply.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.sendResponseHeaders(reply.status(), reply.body().length == 0 ? -1 : reply.body().length);
            if (reply.body().length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(reply.body());
                }
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        http = new VendorHttp(Set.of("http"), this::sleep);
        adapter = adapterFor(List.of("127.0.0.1"), Duration.ofSeconds(60));
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
    }

    private FalImageAdapter adapterFor(List<String> imageHosts, Duration syncDeadline) {
        FalClient client = new FalClient(http, API_KEY, new Settings(base, base, Duration.ofSeconds(30)), clock,
                this::sleep);
        return new FalImageAdapter(http, client, imageHosts, POLL, DEADLINE, syncDeadline);
    }

    private void sleep(Duration wait) {
        waits.add(wait);
        clock.advance(wait);
    }

    private void route(String route, IntFunction<Reply> script) {
        routes.put(route, script);
    }

    private int hitsOn(String route) {
        AtomicInteger count = hits.get(route);
        return count == null ? 0 : count.get();
    }

    private String submitAnswer(String model) {
        return "{\"status\":\"IN_QUEUE\",\"request_id\":\"req-1\",\"status_url\":\"" + base + "/" + model
                + "/requests/req-1/status\",\"response_url\":\"" + base + "/" + model + "/requests/req-1\"}";
    }

    private String imagesAnswer(String... urls) {
        StringBuilder out = new StringBuilder("{\"images\":[");
        for (int i = 0; i < urls.length; i++) {
            out.append(i == 0 ? "" : ",").append("{\"url\":\"").append(urls[i]).append("\"}");
        }
        return out.append("]}").toString();
    }

    /** Wires a queued nano-banana job that completes at once and yields the two images. */
    private void queueNanoBanana(String model) {
        route("POST /" + model, hit -> Reply.of(200, submitAnswer(model)));
        route("GET /" + model + "/requests/req-1/status", hit -> Reply.of(200, "{\"status\":\"COMPLETED\"}"));
        route("GET /" + model + "/requests/req-1",
                hit -> Reply.of(200, imagesAnswer(base + "/img/a.jpg", base + "/img/b.jpg")));
        route("GET /img/a.jpg", hit -> Reply.bytes(FIRST));
        route("GET /img/b.jpg", hit -> Reply.bytes(SECOND));
    }

    private static ImageRequest request(String prompt) {
        return new ImageRequest(prompt, null, null, null, null, null, null, null, null, null);
    }

    private static ImageModelFacts facts(String modelKey) {
        return ImageModelFacts.forModel(modelKey).orElseThrow();
    }

    private ImageOutcome generate(String modelKey, ImageRequest request) {
        return adapter.generate(modelKey, request, facts(modelKey));
    }

    private static Failed failed(ImageOutcome outcome) {
        assertThat(outcome).isInstanceOf(Failed.class);
        return (Failed) outcome;
    }

    private static Generated generated(ImageOutcome outcome) {
        assertThat(outcome).isInstanceOf(Generated.class);
        return (Generated) outcome;
    }

    private JsonNode sentBody(String route) throws Exception {
        return JSON.readTree(seenBodies.get(route));
    }

    @Test
    void nanoBananaWithNoReferenceSubmitsToTheTextEndpointWithTheFourFields() throws Exception {
        queueNanoBanana("fal-ai/nano-banana");

        Generated out = generated(generate("nano-banana", request("a red cup")));

        JsonNode body = sentBody("POST /fal-ai/nano-banana");
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("prompt", "num_images", "aspect_ratio",
                "output_format");
        assertThat(body.path("prompt").asString("")).isEqualTo("a red cup");
        assertThat(body.path("num_images").asInt()).isEqualTo(1);
        assertThat(body.path("aspect_ratio").asString("")).isEqualTo("1:1");
        assertThat(body.path("output_format").asString("")).isEqualTo("jpeg");
        assertThat(hitsOn("POST /fal-ai/nano-banana/edit")).isZero();
        assertThat(seenAuthorization).contains("POST /fal-ai/nano-banana|Key " + API_KEY);
        assertThat(out.images()).hasSize(2);
        assertThat(out.images().get(0).bytes()).isEqualTo(FIRST);
        assertThat(out.images().get(1).bytes()).isEqualTo(SECOND);
        assertThat(out.images().get(0).mediaType()).isEqualTo("image/jpeg");
    }

    @Test
    void theRequestsCountAspectAndFormatReplaceTheDefaultsAndPngIsTheMediaType() throws Exception {
        queueNanoBanana("fal-ai/nano-banana");
        ImageRequest request = new ImageRequest("a red cup", "16:9", 2, "png", null, null, null, null, null, null);

        Generated out = generated(generate("nano-banana", request));

        JsonNode body = sentBody("POST /fal-ai/nano-banana");
        assertThat(body.path("num_images").asInt()).isEqualTo(2);
        assertThat(body.path("aspect_ratio").asString("")).isEqualTo("16:9");
        assertThat(body.path("output_format").asString("")).isEqualTo("png");
        assertThat(out.images()).extracting(image -> image.mediaType()).containsOnly("image/png");
    }

    @Test
    void theMediaTypeFalNamesForAnImageWinsOverTheFormat() {
        route("POST /fal-ai/nano-banana", hit -> Reply.of(200, submitAnswer("fal-ai/nano-banana")));
        route("GET /fal-ai/nano-banana/requests/req-1/status", hit -> Reply.of(200, "{\"status\":\"COMPLETED\"}"));
        route("GET /fal-ai/nano-banana/requests/req-1", hit -> Reply.of(200,
                "{\"images\":[{\"url\":\"" + base + "/img/a.webp\",\"content_type\":\"image/webp\"}]}"));
        route("GET /img/a.webp", hit -> Reply.bytes(FIRST));

        Generated out = generated(generate("nano-banana", request("a red cup")));

        assertThat(out.images().get(0).mediaType()).isEqualTo("image/webp");
    }

    @Test
    void referenceImagesSwitchToTheEditEndpointAndTravelAsDataUris() throws Exception {
        queueNanoBanana("fal-ai/nano-banana/edit");
        byte[] one = {10, 11, 12};
        byte[] two = {20, 21};
        ImageRequest request = new ImageRequest("make it blue", "auto", null, null,
                List.of(new ReferenceImage(one, "image/png"), new ReferenceImage(two, "image/jpeg")), null, null,
                null, null, null);

        generated(generate("nano-banana", request));

        JsonNode body = sentBody("POST /fal-ai/nano-banana/edit");
        assertThat(hitsOn("POST /fal-ai/nano-banana")).isZero();
        assertThat(body.path("aspect_ratio").asString("")).isEqualTo("auto");
        List<String> urls = new ArrayList<>();
        body.path("image_urls").forEach(url -> urls.add(url.asString("")));
        assertThat(urls).containsExactly("data:image/png;base64," + Base64.getEncoder().encodeToString(one),
                "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(two));
    }

    @Test
    void theJobIsPolledEveryThreeSecondsUntilItCompletes() {
        queueNanoBanana("fal-ai/nano-banana");
        route("GET /fal-ai/nano-banana/requests/req-1/status",
                hit -> Reply.of(200, "{\"status\":\"" + (hit <= 2 ? "IN_PROGRESS" : "COMPLETED") + "\"}"));

        generated(generate("nano-banana", request("a red cup")));

        assertThat(hitsOn("GET /fal-ai/nano-banana/requests/req-1/status")).isEqualTo(3);
        assertThat(waits).containsExactly(POLL, POLL, POLL);
    }

    @Test
    void aResultNotYetMaterializedIsFetchedAgainUntilItAnswers() {
        queueNanoBanana("fal-ai/nano-banana");
        route("GET /fal-ai/nano-banana/requests/req-1", hit -> hit < 3 ? Reply.of(422, "")
                : Reply.of(200, imagesAnswer(base + "/img/a.jpg")));

        Generated out = generated(generate("nano-banana", request("a red cup")));

        assertThat(hitsOn("GET /fal-ai/nano-banana/requests/req-1")).isEqualTo(3);
        assertThat(out.images()).hasSize(1);
    }

    @Test
    void aJobStillInProgressAtTheDeadlineIsATimeout() {
        queueNanoBanana("fal-ai/nano-banana");
        route("GET /fal-ai/nano-banana/requests/req-1/status", hit -> Reply.of(200, "{\"status\":\"IN_PROGRESS\"}"));

        Failed out = failed(generate("nano-banana", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.TIMEOUT);
        assertThat(hitsOn("GET /img/a.jpg")).isZero();
    }

    @Test
    void imagen4IsOneSyncCallToTheFastEndpointWithoutTheQueue() throws Exception {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(200, imagesAnswer(base + "/img/a.jpg")));
        route("GET /img/a.jpg", hit -> Reply.bytes(FIRST));
        ImageRequest request = new ImageRequest("a red cup", "16:9", 1, null, null, null, null, null, null, null);

        Generated out = generated(generate("imagen-4", request));

        JsonNode body = sentBody("POST /fal-ai/imagen4/preview/fast");
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("prompt", "aspect_ratio", "num_images");
        assertThat(body.path("aspect_ratio").asString("")).isEqualTo("16:9");
        assertThat(body.path("num_images").asInt()).isEqualTo(1);
        assertThat(seenAuthorization).contains("POST /fal-ai/imagen4/preview/fast|Key " + API_KEY);
        assertThat(waits).isEmpty();
        assertThat(out.images().get(0).bytes()).isEqualTo(FIRST);
        assertThat(out.images().get(0).mediaType()).isEqualTo("image/jpeg");
    }

    @Test
    void imagen4DefaultsItsAspectAndCountFromTheFacts() throws Exception {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(200, imagesAnswer(base + "/img/a.jpg")));
        route("GET /img/a.jpg", hit -> Reply.bytes(FIRST));

        generated(generate("imagen-4", request("a red cup")));

        JsonNode body = sentBody("POST /fal-ai/imagen4/preview/fast");
        assertThat(body.path("aspect_ratio").asString("")).isEqualTo("1:1");
        assertThat(body.path("num_images").asInt()).isEqualTo(1);
    }

    @Test
    void theSyncCallHasASixtySecondDeadline() {
        assertThat(FalImageAdapter.SYNC_DEADLINE).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void aSyncCallThatOutlastsItsDeadlineIsATimeout() {
        adapter = adapterFor(List.of("127.0.0.1"), Duration.ofMillis(300));
        route("POST /fal-ai/imagen4/preview/fast", hit -> null);

        Failed out = failed(generate("imagen-4", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.TIMEOUT);
    }

    @Test
    void imagesAreDownloadedOnlyFromFalMediaHosts() {
        assertThat(FalImageAdapter.IMAGE_HOSTS).containsExactly("*.fal.media");
        adapter = adapterFor(FalImageAdapter.IMAGE_HOSTS, Duration.ofSeconds(60));
        queueNanoBanana("fal-ai/nano-banana");

        Failed out = failed(generate("nano-banana", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(hitsOn("GET /img/a.jpg")).isZero();
        assertThat(hitsOn("GET /img/b.jpg")).isZero();
    }

    @Test
    void aResultImageOnAnotherHostIsRefusedWithoutADownload() {
        route("POST /fal-ai/imagen4/preview/fast",
                hit -> Reply.of(200, imagesAnswer("http://example.com/x.png")));

        Failed out = failed(generate("imagen-4", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void anImageOverTheCapIsRefused() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(200, imagesAnswer(base + "/img/big.jpg")));
        route("GET /img/big.jpg", hit -> Reply.bytes(new byte[(10 * 1024 * 1024) + 1]));

        Failed out = failed(generate("imagen-4", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void theKeyIsNeverSentToTheFileHost() {
        queueNanoBanana("fal-ai/nano-banana");

        generated(generate("nano-banana", request("a red cup")));

        assertThat(seenAuthorization).contains("GET /img/a.jpg|").doesNotContain("GET /img/a.jpg|Key " + API_KEY);
    }

    @Test
    void aResultWithoutImagesIsNoResult() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(200, "{\"images\":[]}"));

        assertThat(failed(generate("imagen-4", request("a red cup"))).reason()).isEqualTo(Reason.NO_RESULT);
    }

    @Test
    void aContentPolicyAnswerIsContentRefusedAndCarriesTheVendorCode() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(422,
                "{\"detail\":[{\"type\":\"content_policy_violation\",\"msg\":\"blocked\"}]}"));

        Failed out = failed(generate("imagen-4", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.CONTENT_REFUSED);
        assertThat(out.vendorStatus()).isEqualTo("422");
        assertThat(out.detail()).contains("content_policy_violation");
    }

    @Test
    void aFailedJobIsRejectedWithItsState() {
        queueNanoBanana("fal-ai/nano-banana");
        route("GET /fal-ai/nano-banana/requests/req-1/status", hit -> Reply.of(200, "{\"status\":\"FAILED\"}"));

        Failed out = failed(generate("nano-banana", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(out.vendorStatus()).isEqualTo("FAILED");
    }

    @Test
    void anUnauthorizedKeyIsNotConfiguredAndTheKeyStaysOutOfTheFailureAndTheLog(CapturedOutput output) {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(401, "bad key " + API_KEY));

        Failed out = failed(generate("imagen-4", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.NOT_CONFIGURED);
        assertThat(out.vendorStatus()).isEqualTo("401");
        assertThat(String.valueOf(out.detail())).doesNotContain(API_KEY);
        assertThat(output.getAll()).doesNotContain(API_KEY);
    }

    @Test
    void aPersistent503IsUnavailableAfterThreeAttempts() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(503, ""));

        Failed out = failed(generate("imagen-4", request("a red cup")));

        assertThat(out.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(out.vendorStatus()).isEqualTo("503");
        assertThat(hitsOn("POST /fal-ai/imagen4/preview/fast")).isEqualTo(3);
    }

    @Test
    void aTransient503ThenAnAnswerIsGenerated() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> hit <= 2 ? Reply.of(503, "")
                : Reply.of(200, imagesAnswer(base + "/img/a.jpg")));
        route("GET /img/a.jpg", hit -> Reply.bytes(FIRST));

        generated(generate("imagen-4", request("a red cup")));

        assertThat(hitsOn("POST /fal-ai/imagen4/preview/fast")).isEqualTo(3);
    }

    @Test
    void aBlankKeyFailsAsNotConfiguredWithoutARequest() {
        FalImageAdapter unconfigured = new FalImageAdapter(http, "  ", DEADLINE);

        Failed out = failed(unconfigured.generate("nano-banana", request("a red cup"), facts("nano-banana")));

        assertThat(out.reason()).isEqualTo(Reason.NOT_CONFIGURED);
        assertThat(hits).isEmpty();
    }

    @Test
    void aModelKeyThatIsNotFalsIsInvalid() {
        Failed out = failed(adapter.generate("ideogram-v3-turbo", request("a red cup"), facts("ideogram-v3-turbo")));

        assertThat(out.reason()).isEqualTo(Reason.INVALID_REQUEST);
        assertThat(hits).isEmpty();
    }

}

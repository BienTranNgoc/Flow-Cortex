package com.flowcortex.llm.image.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Generated;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.vendor.VendorHttp;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The Gemini image adapter against a local stand-in for generateContent, over real HTTP. */
class GeminiImageAdapterTest {

    private static final String KEY = "fake-gemini-key-7d21";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
    private static final String PNG_B64 = Base64.getEncoder().encodeToString(PNG);

    private record Seen(String method, String path, String query, String key, String body) {
    }

    private record Reply(int status, String body) {
    }

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final List<Duration> waits = new ArrayList<>();
    private HttpServer server;
    private IntFunction<Reply> script = hit -> new Reply(200, imageBody("image/png", PNG_B64));

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] request = exchange.getRequestBody().readAllBytes();
        seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst("x-goog-api-key"),
                new String(request, StandardCharsets.UTF_8)));
        Reply reply = script.apply(seen.size());
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private GeminiImageAdapter adapter(String apiKey) {
        GeminiProperties properties = new GeminiProperties(apiKey,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/"), null, null, null);
        return new GeminiImageAdapter(properties, Duration.ofSeconds(30),
                new VendorHttp(Set.of("http"), waits::add), waits::add);
    }

    private ImageOutcome generate(String modelKey, ImageRequest request) {
        return adapter(KEY).generate(modelKey, request, ImageModelFacts.forModel(modelKey).orElseThrow());
    }

    private static ImageRequest prompt(String prompt) {
        return new ImageRequest(prompt, null, null, null, null, null, null, null, null, null);
    }

    private static String imageBody(String mediaType, String base64) {
        String mime = mediaType == null ? "" : "\"mimeType\":\"" + mediaType + "\",";
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"here\"},{\"inlineData\":{" + mime
                + "\"data\":\"" + base64 + "\"}}]},\"finishReason\":\"STOP\"}]}";
    }

    private static final String NO_IMAGE = "{\"candidates\":[{\"content\":{\"parts\":[]},\"finishReason\":\"STOP\"}]}";

    @ParameterizedTest
    @CsvSource({
        "nano-banana-pro,gemini-3-pro-image",
        "nano-banana-2,gemini-3.1-flash-image",
        "nano-banana-2-lite,gemini-3.1-flash-lite-image"
    })
    void modelKeyMapsToTheVendorModel(String modelKey, String vendorModel) {
        ImageOutcome outcome = generate(modelKey, prompt("a red fox"));

        assertThat(outcome).isInstanceOf(Generated.class);
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).method()).isEqualTo("POST");
        assertThat(seen.get(0).path()).isEqualTo("/v1beta/models/" + vendorModel + ":generateContent");
    }

    @Test
    void theRequestAsksForImageOutputAndInlinesTheReferences() throws Exception {
        ReferenceImage first = new ReferenceImage(new byte[] {1, 2, 3}, "image/png");
        ReferenceImage second = new ReferenceImage(new byte[] {4, 5}, "image/jpeg");
        ImageRequest request = new ImageRequest("fuse the faces", "16:9", null, null, List.of(first, second), null,
                null, null, null, null);

        generate("nano-banana-pro", request);

        Seen call = seen.get(0);
        assertThat(call.key()).isEqualTo(KEY);
        assertThat(call.query()).isNull();
        JsonNode body = JSON.readTree(call.body());
        assertThat(body.at("/generationConfig/responseModalities").get(0).asString()).isEqualTo("IMAGE");
        assertThat(body.at("/generationConfig/responseModalities")).hasSize(1);
        assertThat(body.at("/generationConfig/imageConfig/aspectRatio").asString()).isEqualTo("16:9");
        JsonNode parts = body.at("/contents/0/parts");
        assertThat(body.at("/contents/0/role").asString()).isEqualTo("user");
        assertThat(parts).hasSize(3);
        assertThat(parts.get(0).get("text").asString()).isEqualTo("fuse the faces");
        assertThat(parts.get(1).at("/inlineData/mimeType").asString()).isEqualTo("image/png");
        assertThat(Base64.getDecoder().decode(parts.get(1).at("/inlineData/data").asString()))
                .containsExactly(1, 2, 3);
        assertThat(parts.get(2).at("/inlineData/mimeType").asString()).isEqualTo("image/jpeg");
        assertThat(Base64.getDecoder().decode(parts.get(2).at("/inlineData/data").asString()))
                .containsExactly(4, 5);
    }

    @Test
    void aTextOnlyRequestSendsNoAspectRatioAndNoInlineData() throws Exception {
        generate("nano-banana-2", prompt("a quiet lake"));

        JsonNode body = JSON.readTree(seen.get(0).body());
        assertThat(body.at("/generationConfig/imageConfig").isMissingNode()).isTrue();
        assertThat(body.at("/contents/0/parts")).hasSize(1);
    }

    @Test
    void noImageTwiceThenAnImageSucceedsOnTheThirdAttempt() {
        script = hit -> hit < 3 ? new Reply(200, NO_IMAGE) : new Reply(200, imageBody("image/png", PNG_B64));

        ImageOutcome outcome = generate("nano-banana-pro", prompt("a red fox"));

        assertThat(seen).hasSize(3);
        assertThat(outcome).isInstanceOf(Generated.class);
        assertThat(waits).containsExactly(Duration.ofMillis(1500), Duration.ofMillis(1500));
    }

    @Test
    void noImageThreeTimesIsNoResult() {
        script = hit -> new Reply(200, NO_IMAGE);

        ImageOutcome outcome = generate("nano-banana-pro", prompt("a red fox"));

        assertThat(seen).hasSize(3);
        assertThat(outcome).isInstanceOf(Failed.class);
        assertThat(((Failed) outcome).reason()).isEqualTo(Reason.NO_RESULT);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"candidates\":[{\"finishReason\":\"SAFETY\"}]}|SAFETY",
        "{\"candidates\":[{\"finishReason\":\"PROHIBITED_CONTENT\"}]}|PROHIBITED_CONTENT",
        "{\"candidates\":[{\"finishReason\":\"RECITATION\"}]}|RECITATION",
        "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}|SAFETY",
        "{\"promptFeedback\":{\"blockReason\":\"BLOCKLIST\"}}|BLOCKLIST"
    })
    void aSafetyBlockIsContentRefusedAfterOneCall(String answer, String code) {
        script = hit -> new Reply(200, answer);

        ImageOutcome outcome = generate("nano-banana-pro", prompt("a red fox"));

        assertThat(seen).hasSize(1);
        assertThat(waits).isEmpty();
        assertThat(outcome).isInstanceOf(Failed.class);
        Failed failed = (Failed) outcome;
        assertThat(failed.reason()).isEqualTo(Reason.CONTENT_REFUSED);
        assertThat(failed.detail()).contains(code).doesNotContain("a red fox");
    }

    @Test
    void anInlineImageIsDecodedWithItsMediaType() {
        script = hit -> new Reply(200, imageBody("image/webp", PNG_B64));

        ImageOutcome outcome = generate("nano-banana-2", prompt("a red fox"));

        Generated generated = (Generated) outcome;
        assertThat(generated.images()).hasSize(1);
        assertThat(generated.images().get(0).bytes()).containsExactly(PNG);
        assertThat(generated.images().get(0).mediaType()).isEqualTo("image/webp");
    }

    @Test
    void anImageWithoutAMediaTypeFallsBackToJpeg() {
        script = hit -> new Reply(200, imageBody(null, PNG_B64));

        Generated generated = (Generated) generate("nano-banana-2", prompt("a red fox"));

        assertThat(generated.images().get(0).mediaType()).isEqualTo("image/jpeg");
    }

    @Test
    void anImageThatIsNotBase64IsRejectedWithoutRetry() {
        script = hit -> new Reply(200, imageBody("image/png", "%%not base64%%"));

        ImageOutcome outcome = generate("nano-banana-2", prompt("a red fox"));

        assertThat(seen).hasSize(1);
        assertThat(((Failed) outcome).reason()).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void aBlankKeyIsNotConfiguredAndSendsNothing() {
        ImageOutcome outcome = adapter(" ").generate("nano-banana-pro", prompt("a red fox"),
                ImageModelFacts.forModel("nano-banana-pro").orElseThrow());

        assertThat(seen).isEmpty();
        assertThat(((Failed) outcome).reason()).isEqualTo(Reason.NOT_CONFIGURED);
    }

    @Test
    void anUnknownModelKeyIsInvalidAndSendsNothing() {
        ImageOutcome outcome = adapter(KEY).generate("nano-banana", prompt("a red fox"),
                ImageModelFacts.forModel("nano-banana").orElseThrow());

        assertThat(seen).isEmpty();
        assertThat(((Failed) outcome).reason()).isEqualTo(Reason.INVALID_REQUEST);
    }

    @Test
    void aRateLimitMapsOneToOneAndNeverEchoesTheKey() {
        script = hit -> new Reply(429, "{\"error\":{\"message\":\"quota for " + KEY + " exceeded\"}}");

        Failed failed = (Failed) generate("nano-banana-pro", prompt("a red fox"));

        assertThat(failed.reason()).isEqualTo(Reason.RATE_LIMITED);
        assertThat(failed.vendorStatus()).isEqualTo("429");
        assertThat(failed.detail()).doesNotContain(KEY);
    }

    @Test
    void aRejectedKeyIsNotConfigured() {
        script = hit -> new Reply(403, "{\"error\":{\"message\":\"denied\"}}");

        Failed failed = (Failed) generate("nano-banana-pro", prompt("a red fox"));

        assertThat(failed.reason()).isEqualTo(Reason.NOT_CONFIGURED);
        assertThat(seen).hasSize(1);
    }

    @Test
    void coversMetadataNonJsonDeadlineExpiredInterruptAndNoTrailingSlash() {
        GeminiProperties noSlash = new GeminiProperties(KEY,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta"), null, null, null);
        GeminiImageAdapter direct = new GeminiImageAdapter(noSlash, Duration.ofSeconds(10),
                new VendorHttp(Set.of("http"), waits::add), waits::add);
        assertThat(direct.providerKey()).isEqualTo("gemini-image");
        assertThat(direct.modelKeys()).contains("nano-banana-pro");

        script = hit -> new Reply(200, "<html>not json</html>");
        assertThat(((Failed) direct.generate("nano-banana-pro", prompt("fox"),
                ImageModelFacts.forModel("nano-banana-pro").orElseThrow())).reason())
                .isEqualTo(Reason.VENDOR_REJECTED);

        GeminiImageAdapter zeroDeadline = new GeminiImageAdapter(noSlash, Duration.ZERO,
                new VendorHttp(Set.of("http"), waits::add), waits::add);
        assertThat(((Failed) zeroDeadline.generate("nano-banana-pro", prompt("fox"),
                ImageModelFacts.forModel("nano-banana-pro").orElseThrow())).reason())
                .isEqualTo(Reason.TIMEOUT);

        script = hit -> new Reply(200, NO_IMAGE);
        GeminiImageAdapter interrupting = new GeminiImageAdapter(noSlash, Duration.ofSeconds(10),
                new VendorHttp(Set.of("http"), waits::add), wait -> {
                    throw new InterruptedException("stop");
                });
        assertThat(((Failed) interrupting.generate("nano-banana-pro", prompt("fox"),
                ImageModelFacts.forModel("nano-banana-pro").orElseThrow())).reason())
                .isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(Thread.interrupted()).isTrue();

        script = hit -> new Reply(200, "{\"candidates\":[{\"finishReason\":\"OTHER\"}],\"promptFeedback\":{\"blockReason\":\"OTHER\"}}");
        assertThat(((Failed) direct.generate("nano-banana-pro", new ImageRequest("fox", "  ", null, null, null,
                null, null, null, null, null), ImageModelFacts.forModel("nano-banana-pro").orElseThrow())).reason())
                .isEqualTo(Reason.NO_RESULT);
    }
}

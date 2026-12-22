package com.flowcortex.llm.vendor;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.vendor.VendorCall.Classified;
import com.flowcortex.llm.vendor.VendorFailure.Reason;
import com.flowcortex.llm.vendor.VendorResult.Failed;
import com.flowcortex.llm.vendor.VendorResult.Ok;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class VendorHttpTest {

    private static final String KEY = "Key sk-live-0123456789abcdef";

    private static final String KEY_VALUE = "sk-live-0123456789abcdef";

    private static final Duration DEADLINE = Duration.ofSeconds(5);

    private record Reply(int status, byte[] body, Map<String, String> headers) {

        static Reply of(int status, String body) {
            return new Reply(status, body.getBytes(StandardCharsets.UTF_8), Map.of());
        }
    }

    /** A local server that answers hit N with {@code script.apply(N)}; N starts at 1. */
    private static final class Stub {

        final HttpServer server;

        final AtomicInteger hits = new AtomicInteger();

        final List<String> requestHeaders = new CopyOnWriteArrayList<>();

        final List<String> requestBodies = new CopyOnWriteArrayList<>();

        final CountDownLatch release = new CountDownLatch(1);

        Stub(IntFunction<Reply> script) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                int hit = hits.incrementAndGet();
                exchange.getRequestHeaders().forEach((name, values) -> requestHeaders.add(name + ": " + values.get(0)));
                requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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
        }

        String url(String path) {
            return "http://127.0.0.1:" + server.getAddress().getPort() + path;
        }

        void stop() {
            release.countDown();
            server.stop(0);
        }
    }

    private final List<Stub> stubs = new ArrayList<>();

    private final List<Duration> waits = new ArrayList<>();

    private final VendorHttp http = new VendorHttp(Set.of("http"), waits::add);

    @AfterEach
    void stopServers() {
        stubs.forEach(Stub::stop);
    }

    private Stub stub(IntFunction<Reply> script) throws IOException {
        Stub stub = new Stub(script);
        stubs.add(stub);
        return stub;
    }

    private static VendorCall get(String url) {
        return VendorCall.get(url, List.of("127.0.0.1"), DEADLINE).header("Authorization", KEY);
    }

    private static VendorFailure failureOf(VendorResult<VendorResponse> result) {
        assertThat(result).isInstanceOf(Failed.class);
        return ((Failed<VendorResponse>) result).failure();
    }

    @Test
    void aRedirectIsNotFollowedAndTheSecondHostIsNeverContacted() throws IOException {
        Stub elsewhere = stub(hit -> Reply.of(200, "ok"));
        Stub origin = stub(hit -> new Reply(302, new byte[0], Map.of("Location", elsewhere.url("/stolen"))));

        VendorFailure failure = failureOf(http.send(get(origin.url("/image.png"))));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure.vendorStatus()).isEqualTo("302");
        assertThat(failure.detail()).contains("redirect");
        assertThat(origin.hits.get()).isEqualTo(1);
        assertThat(elsewhere.hits.get()).isZero();
    }

    @Test
    void aChunkedBodyOverTheCapStopsAtTheCap() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "x".repeat(64 * 1024)));

        VendorFailure failure = failureOf(http.send(get(stub.url("/big")).maxBodyBytes(1024)));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure.detail()).contains("1024");
    }

    @Test
    void aBodyWhoseDeclaredLengthIsOverTheCapIsRefusedBeforeItIsRead() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "x".repeat(5_000)));

        VendorFailure failure = failureOf(http.send(get(stub.url("/big")).maxBodyBytes(1024)));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure.detail()).contains("1024");
    }

    @Test
    void aBodyAtTheCapIsRead() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "x".repeat(1024)));

        VendorResult<VendorResponse> result = http.send(get(stub.url("/edge")).maxBodyBytes(1024));

        assertThat(result).isInstanceOfSatisfying(Ok.class,
                ok -> assertThat(((VendorResponse) ok.value()).body()).hasSize(1024));
    }

    @Test
    void aNonHttpsUrlIsRefusedWithoutARequest() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "ok"));

        VendorFailure failure = failureOf(new VendorHttp().send(get(stub.url("/image.png"))));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure.detail()).contains("scheme");
        assertThat(stub.hits.get()).isZero();
    }

    @Test
    void aHostTheProviderDidNotDeclareIsRefusedWithoutARequest() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "ok"));
        VendorCall call = VendorCall.get(stub.url("/x.png"), List.of("v3.fal.media"), DEADLINE);

        VendorFailure failure = failureOf(http.send(call));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure.detail()).contains("127.0.0.1");
        assertThat(stub.hits.get()).isZero();
    }

    @Test
    void aUrlWithUserInfoOrNoHostIsRefusedWithoutARequest() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "ok"));
        String withUserInfo = "http://attacker@127.0.0.1:" + stub.server.getAddress().getPort() + "/x";

        assertThat(failureOf(http.send(get(withUserInfo))).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failureOf(http.send(get("not a url"))).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failureOf(http.send(get("/relative"))).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(stub.hits.get()).isZero();
    }

    @Test
    void hostPatternsMatchAnExactHostOrAnySubdomainOnly() {
        List<String> patterns = List.of("queue.fal.run", "*.fal.media");

        assertThat(VendorHttp.hostMatches("queue.fal.run", patterns)).isTrue();
        assertThat(VendorHttp.hostMatches("QUEUE.fal.run", patterns)).isTrue();
        assertThat(VendorHttp.hostMatches("v3.fal.media", patterns)).isTrue();
        assertThat(VendorHttp.hostMatches("a.b.fal.media", patterns)).isTrue();
        assertThat(VendorHttp.hostMatches("fal.media", patterns)).isFalse();
        assertThat(VendorHttp.hostMatches("evilfal.media", patterns)).isFalse();
        assertThat(VendorHttp.hostMatches("fal.media.evil.com", patterns)).isFalse();
        assertThat(VendorHttp.hostMatches("fal.run", patterns)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"401,NOT_CONFIGURED", "403,NOT_CONFIGURED", "400,VENDOR_REJECTED", "422,VENDOR_REJECTED",
            "404,VENDOR_REJECTED", "429,RATE_LIMITED", "503,VENDOR_UNAVAILABLE", "500,VENDOR_UNAVAILABLE"})
    void aVendorStatusMapsToItsReason(int status, Reason reason) throws IOException {
        Stub stub = stub(hit -> Reply.of(status, "no"));

        VendorFailure failure = failureOf(http.send(get(stub.url("/x")).attempts(1)));

        assertThat(failure.reason()).isEqualTo(reason);
        assertThat(failure.vendorStatus()).isEqualTo(String.valueOf(status));
    }

    @Test
    void aTransientFailureIsRetriedWithExponentialBackoffUntilItSucceeds() throws IOException {
        Stub stub = stub(hit -> hit < 3 ? Reply.of(503, "busy") : Reply.of(200, "done"));

        VendorResult<VendorResponse> result = http.send(get(stub.url("/x")));

        assertThat(result).isInstanceOfSatisfying(Ok.class,
                ok -> assertThat(new String(((VendorResponse) ok.value()).body(), StandardCharsets.UTF_8))
                        .isEqualTo("done"));
        assertThat(stub.hits.get()).isEqualTo(3);
        assertThat(waits).containsExactly(Duration.ofMillis(500), Duration.ofMillis(1000));
    }

    @Test
    void aFailureThatPersistsEndsAsUnavailableAfterThreeAttempts() throws IOException {
        Stub stub = stub(hit -> Reply.of(503, "busy"));

        VendorFailure failure = failureOf(http.send(get(stub.url("/x"))));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(stub.hits.get()).isEqualTo(3);
        assertThat(waits).hasSize(2);
    }

    @Test
    void aCallThatOptsOutOfRetriesMakesOneAttempt() throws IOException {
        Stub stub = stub(hit -> Reply.of(503, "busy"));

        VendorFailure failure = failureOf(http.send(get(stub.url("/x")).attempts(1)));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(stub.hits.get()).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void aRateLimitAndARejectionAreNotRetried() throws IOException {
        Stub limited = stub(hit -> Reply.of(429, "slow down"));
        Stub rejected = stub(hit -> Reply.of(400, "bad"));

        http.send(get(limited.url("/x")));
        http.send(get(rejected.url("/x")));

        assertThat(limited.hits.get()).isEqualTo(1);
        assertThat(rejected.hits.get()).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void aConnectionErrorIsUnavailableAndRetried() throws IOException {
        Stub gone = stub(hit -> Reply.of(200, "ok"));
        String url = gone.url("/x");
        gone.stop();

        VendorFailure failure = failureOf(http.send(get(url)));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(waits).hasSize(2);
    }

    @Test
    void aPassedDeadlineIsATimeoutAndIsNotRetried() throws IOException {
        Stub stalled = stub(hit -> null);
        VendorCall call = VendorCall.get(stalled.url("/x"), List.of("127.0.0.1"), Duration.ofMillis(300));

        long started = System.nanoTime();
        VendorFailure failure = failureOf(http.send(call));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(failure.reason()).isEqualTo(Reason.TIMEOUT);
        assertThat(stalled.hits.get()).isEqualTo(1);
        assertThat(waits).isEmpty();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void theDeadlineBoundsTheWholeCallSoRetriesDoNotMultiplyIt() throws IOException {
        Stub slow503 = stub(hit -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Reply.of(503, "busy");
        });
        VendorCall call = VendorCall.get(slow503.url("/x"), List.of("127.0.0.1"), Duration.ofMillis(300));

        VendorFailure failure = failureOf(http.send(call));

        assertThat(failure.reason()).isEqualTo(Reason.TIMEOUT);
        assertThat(slow503.hits.get()).isEqualTo(2);
    }

    @Test
    void aClassifierReadsTheVendorsOwnErrorBody() throws IOException {
        Stub stub = stub(hit -> Reply.of(422, "{\"code\":\"policy\"}"));
        VendorCall call = get(stub.url("/x")).errorClassifier((status, body) -> status == 422
                ? Optional.of(new Classified(Reason.CONTENT_REFUSED, "policy"))
                : Optional.empty());

        VendorFailure failure = failureOf(http.send(call));

        assertThat(failure.reason()).isEqualTo(Reason.CONTENT_REFUSED);
        assertThat(failure.vendorCode()).isEqualTo("policy");
        assertThat(failure.vendorStatus()).isEqualTo("422");
    }

    @Test
    void aSuccessCarriesTheStatusHeadersAndBody() throws IOException {
        Stub stub = stub(hit -> new Reply(200, "{\"a\":1}".getBytes(StandardCharsets.UTF_8),
                Map.of("X-Fal-Billable-Units", "3")));

        VendorResult<VendorResponse> result = http.send(get(stub.url("/x")));

        assertThat(result).isInstanceOfSatisfying(Ok.class, ok -> {
            VendorResponse response = (VendorResponse) ok.value();
            assertThat(response.status()).isEqualTo(200);
            assertThat(response.header("x-fal-billable-units")).contains("3");
            assertThat(response.header("missing")).isEmpty();
        });
    }

    @Test
    void aPostSendsItsHeadersAndBody() throws IOException {
        Stub stub = stub(hit -> Reply.of(200, "{}"));
        VendorCall call = VendorCall.post(stub.url("/submit"), List.of("127.0.0.1"), DEADLINE, "application/json",
                "{\"prompt\":\"a red cup\"}".getBytes(StandardCharsets.UTF_8)).header("Authorization", KEY);

        http.send(call);

        assertThat(stub.requestBodies).containsExactly("{\"prompt\":\"a red cup\"}");
        assertThat(stub.requestHeaders).anyMatch(line -> line.equalsIgnoreCase("Authorization: " + KEY));
        assertThat(stub.requestHeaders).anyMatch(line -> line.equalsIgnoreCase("Content-Type: application/json"));
    }

    @Test
    void theKeyAndTheQueryStringNeverReachTheLogOrTheFailure(CapturedOutput output) throws IOException {
        String echoed = "{\"detail\":\"bad credentials " + KEY_VALUE + " for https://v3.fal.media/f.png?sig=SECRETSIG\"}";
        Stub stub = stub(hit -> Reply.of(500, echoed));

        VendorFailure failure = failureOf(
                http.send(get(stub.url("/x/requests/abc/status?token=QUERYTOKEN&sig=SECRETSIG"))));

        String everything = failure.detail() + failure.vendorStatus() + failure.vendorCode() + output.getAll();
        assertThat(output.getAll()).contains("vendor call failed");
        assertThat(failure.detail()).contains("500");
        assertThat(everything).doesNotContain(KEY_VALUE).doesNotContain("QUERYTOKEN").doesNotContain("SECRETSIG")
                .doesNotContain("Authorization").doesNotContain("token=").doesNotContain("sig=");
    }

    @Test
    void aTransportErrorNamesOnlyTheExceptionType(CapturedOutput output) throws IOException {
        Stub gone = stub(hit -> Reply.of(200, "ok"));
        String url = gone.url("/x?apikey=QUERYSECRET");
        gone.stop();

        VendorFailure failure = failureOf(http.send(get(url)));

        assertThat(failure.detail() + output.getAll()).doesNotContain("QUERYSECRET").doesNotContain(KEY_VALUE);
    }

    @Test
    void handlesZeroDeadlineInvalidHeaderInterruptedSleepAndInterruptedCall() throws IOException {
        Stub stub = stub(hit -> Reply.of(503, "busy"));

        VendorFailure zeroDeadline = failureOf(http.send(
                VendorCall.get(stub.url("/x"), List.of("127.0.0.1"), Duration.ZERO)));
        assertThat(zeroDeadline.reason()).isEqualTo(Reason.TIMEOUT);

        VendorFailure badHeader = failureOf(http.send(
                get(stub.url("/x")).header("Bad\r\nHeader", "value").attempts(1)));
        assertThat(badHeader.reason()).isEqualTo(Reason.VENDOR_REJECTED);

        VendorHttp interruptingSleeper = new VendorHttp(Set.of("http"), wait -> {
            throw new InterruptedException("stop");
        });
        VendorFailure interruptedBackoff = failureOf(interruptingSleeper.send(get(stub.url("/x"))));
        assertThat(interruptedBackoff.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(Thread.interrupted()).isTrue();

        Stub slow = stub(hit -> null);
        Thread.currentThread().interrupt();
        VendorFailure interruptedSend = failureOf(http.send(get(slow.url("/x"))));
        assertThat(interruptedSend.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void handlesChunkedStreamingOverflowAndPostEmptyBodyAndRedactionEdgeCases() throws IOException {
        HttpServer chunkedServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        chunkedServer.setExecutor(Executors.newCachedThreadPool());
        chunkedServer.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("a".repeat(2048).getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException ignored) {
                // Client cancels when cap is exceeded.
            }
            exchange.close();
        });
        chunkedServer.start();
        try {
            String url = "http://127.0.0.1:" + chunkedServer.getAddress().getPort() + "/chunked";
            VendorFailure overflow = failureOf(http.send(get(url).maxBodyBytes(256).attempts(1)));
            assertThat(overflow.reason()).isEqualTo(Reason.VENDOR_REJECTED);
            assertThat(overflow.detail()).contains("256");
        } finally {
            chunkedServer.stop(0);
        }

        Stub postStub = stub(hit -> Reply.of(200, "ok"));
        VendorCall emptyPost = VendorCall.post(postStub.url("/empty"), List.of("127.0.0.1"), DEADLINE,
                "application/json", new byte[0]).attempts(0);
        assertThat(http.send(emptyPost)).isInstanceOf(Ok.class);

        Map<String, String> headers = new java.util.HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("X-Empty", "   ");
        headers.put("X-Null", null);
        headers.put("Authorization", "Key abcd123456");
        List<String> secrets = VendorRedaction.secretsOf(headers);
        assertThat(secrets).contains("Key abcd123456", "abcd123456").doesNotContain("Key");

        List<String> secretList = new ArrayList<>();
        secretList.add(null);
        secretList.add("   ");
        secretList.add("secret123");
        assertThat(VendorRedaction.excerpt((String) null, 10, secretList)).isEmpty();
        assertThat(VendorRedaction.excerpt("prefix secret123 " + "x".repeat(50), 20, secretList))
                .endsWith("...")
                .doesNotContain("secret123");

        VendorFailure defaults = new VendorFailure(Reason.TIMEOUT, null, null, null);
        assertThat(defaults.vendorStatus()).isEmpty();
        assertThat(defaults.vendorCode()).isEmpty();
        assertThat(defaults.detail()).isEmpty();
    }
}

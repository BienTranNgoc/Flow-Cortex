package com.flowcortex.llm.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.flowcortex.llm.vendor.FalClient.FalResult;
import com.flowcortex.llm.vendor.FalClient.Job;
import com.flowcortex.llm.vendor.FalClient.JobState;
import com.flowcortex.llm.vendor.FalClient.Settings;
import com.flowcortex.llm.vendor.VendorFailure.Reason;
import com.flowcortex.llm.vendor.VendorResult.Failed;
import com.flowcortex.llm.vendor.VendorResult.Ok;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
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

@ExtendWith(OutputCaptureExtension.class)
class FalClientTest {

    private static final String API_KEY = "fal-test-key-0123456789";

    private static final String MODEL = "fal-ai/nano-banana";

    private static final String BODY = "{\"prompt\":\"a red cup\"}";

    private static final Duration POLL = Duration.ofSeconds(3);

    private static final Duration FAR = Duration.ofSeconds(600);

    private record Reply(int status, String body, Map<String, String> headers) {

        static Reply of(int status, String body) {
            return new Reply(status, body, Map.of());
        }
    }

    /** A manual clock; the sleeper moves it, so a 600 s poll takes no real time. */
    private static final class ManualClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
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

    private final List<String> seenBodies = new CopyOnWriteArrayList<>();

    private final CountDownLatch release = new CountDownLatch(1);

    private final ManualClock clock = new ManualClock();

    private final List<Duration> waits = new ArrayList<>();

    private String base;

    private FalClient fal;

    private Job job;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            int hit = hits.computeIfAbsent(route, key -> new AtomicInteger()).incrementAndGet();
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            seenAuthorization.add(authorization == null ? "" : authorization);
            seenBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            reply.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        VendorHttp http = new VendorHttp(Set.of("http"), this::sleep);
        fal = new FalClient(http, API_KEY, new Settings(base, base, Duration.ofSeconds(30)), clock, this::sleep);
        job = new Job("req-1", base + "/fal-ai/nano-banana/requests/req-1/status",
                base + "/fal-ai/nano-banana/requests/req-1");
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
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

    private String submitAnswer() {
        return "{\"status\":\"IN_QUEUE\",\"request_id\":\"req-1\",\"status_url\":\"" + job.statusUrl()
                + "\",\"response_url\":\"" + job.responseUrl() + "\"}";
    }

    private static String status(String state) {
        return "{\"status\":\"" + state + "\"}";
    }

    private static final String STATUS_ROUTE = "GET /fal-ai/nano-banana/requests/req-1/status";

    private static final String RESULT_ROUTE = "GET /fal-ai/nano-banana/requests/req-1";

    private static <T> T ok(VendorResult<T> result) {
        assertThat(result).isInstanceOf(Ok.class);
        return ((Ok<T>) result).value();
    }

    private static VendorFailure failure(VendorResult<?> result) {
        assertThat(result).isInstanceOf(Failed.class);
        return ((Failed<?>) result).failure();
    }

    @Test
    void submitThenPollThroughInProgressThenFetchTheResult() {
        route("POST /fal-ai/nano-banana", hit -> Reply.of(200, submitAnswer()));
        route(STATUS_ROUTE, hit -> Reply.of(200, status(hit <= 2 ? "IN_PROGRESS" : "COMPLETED")));
        route(RESULT_ROUTE, hit -> Reply.of(200, "{\"images\":[{\"url\":\"https://v3.fal.media/a.jpg\"}]}"));

        Job submitted = ok(fal.submit(MODEL, BODY));
        Job done = ok(fal.poll(submitted, POLL, FAR));
        FalResult result = ok(fal.result(done));

        assertThat(submitted.requestId()).isEqualTo("req-1");
        assertThat(seenBodies.get(0)).isEqualTo(BODY);
        assertThat(result.body().path("images").get(0).path("url").asText()).isEqualTo("https://v3.fal.media/a.jpg");
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(3);
        assertThat(waits).containsExactly(POLL, POLL, POLL);
        assertThat(seenAuthorization).isNotEmpty().allMatch(("Key " + API_KEY)::equals);
    }

    @Test
    void aResultThatAnswers422ThenSucceedsIsRefetched() {
        route(RESULT_ROUTE, hit -> hit <= 2 ? Reply.of(422, "{\"detail\":\"not ready\"}")
                : Reply.of(200, "{\"images\":[]}"));

        FalResult result = ok(fal.result(job));

        assertThat(result.body().has("images")).isTrue();
        assertThat(hitsOn(RESULT_ROUTE)).isEqualTo(3);
        assertThat(waits).containsExactly(Duration.ofMillis(1500), Duration.ofMillis(1500));
    }

    @Test
    void aResultThatKeepsAnswering422EndsWithNoResultAfterSixFetches() {
        route(RESULT_ROUTE, hit -> Reply.of(422, "{\"detail\":\"not ready\"}"));

        VendorFailure failure = failure(fal.result(job));

        assertThat(failure.reason()).isEqualTo(Reason.NO_RESULT);
        assertThat(failure.vendorStatus()).isEqualTo("422");
        assertThat(hitsOn(RESULT_ROUTE)).isEqualTo(6);
        assertThat(waits).hasSize(5).allMatch(Duration.ofMillis(1500)::equals);
    }

    @Test
    void aResult422CarryingAFalCodeIsMappedByItWithoutRefetching() {
        route(RESULT_ROUTE, hit -> Reply.of(422, "{\"detail\":[{\"type\":\"content_policy_violation\",\"msg\":\"no\"}]}"));
        assertThat(failure(fal.result(job)).reason()).isEqualTo(Reason.CONTENT_REFUSED);
        assertThat(failure(fal.result(job)).vendorCode()).isEqualTo("content_policy_violation");
        assertThat(hitsOn(RESULT_ROUTE)).isEqualTo(2);

        route(RESULT_ROUTE, hit -> Reply.of(422, "{\"detail\":[{\"type\":\"no_media_generated\"}]}"));
        assertThat(failure(fal.result(job)).reason()).isEqualTo(Reason.NO_RESULT);

        route(RESULT_ROUTE, hit -> Reply.of(422, "{\"detail\":[{\"type\":\"image_too_small\"}]}"));
        assertThat(failure(fal.result(job)).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(waits).isEmpty();
    }

    @Test
    void aSubmitThatAnswers422IsRejectedNotRetried() {
        route("POST /fal-ai/nano-banana", hit -> Reply.of(422, "{\"detail\":[{\"type\":\"value_error\"}]}"));

        VendorFailure failure = failure(fal.submit(MODEL, BODY));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure.vendorCode()).isEqualTo("value_error");
        assertThat(hitsOn("POST /fal-ai/nano-banana")).isEqualTo(1);
    }

    @Test
    void aFailedOrErroredJobIsRejected() {
        route(STATUS_ROUTE, hit -> Reply.of(200, status("FAILED")));
        VendorFailure failed = failure(fal.poll(job, POLL, FAR));
        assertThat(failed.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failed.vendorStatus()).isEqualTo("FAILED");

        route(STATUS_ROUTE, hit -> Reply.of(200, status("ERROR")));
        VendorFailure errored = failure(fal.poll(job, POLL, FAR));
        assertThat(errored.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(errored.vendorStatus()).isEqualTo("ERROR");
    }

    @Test
    void anUnknownStatusIsRejected() {
        route(STATUS_ROUTE, hit -> Reply.of(200, status("SOMETHING_NEW")));

        assertThat(failure(fal.status(job)).reason()).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void aSingleStatusReadReturnsTheStateWithoutPolling() {
        route(STATUS_ROUTE, hit -> Reply.of(200, status("IN_PROGRESS")));

        JobState state = ok(fal.status(job));

        assertThat(state).isEqualTo(JobState.IN_PROGRESS);
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void aCallThatTakesOneAttemptIsNotRetriedOn503() {
        route("POST /fal-ai/nano-banana", hit -> Reply.of(503, "busy"));
        route(STATUS_ROUTE, hit -> Reply.of(503, "busy"));
        route(RESULT_ROUTE, hit -> Reply.of(503, "busy"));

        assertThat(failure(fal.submit(MODEL, BODY, 1)).reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(failure(fal.status(job, 1)).reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(failure(fal.result(job, 1)).reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);

        assertThat(hitsOn("POST /fal-ai/nano-banana")).isEqualTo(1);
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(1);
        assertThat(hitsOn(RESULT_ROUTE)).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void aPollWhoseStatusReadsTakeOneAttemptStopsOnTheFirst503() {
        route(STATUS_ROUTE, hit -> Reply.of(503, "busy"));

        VendorFailure failure = failure(fal.poll(job, POLL, FAR, 1));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(1);
    }

    @Test
    void aCallWithNoCountGetsThreeAttemptsOn503() {
        route("POST /fal-ai/nano-banana", hit -> hit < 3 ? Reply.of(503, "busy") : Reply.of(200, submitAnswer()));

        Job submitted = ok(fal.submit(MODEL, BODY));

        assertThat(submitted.requestId()).isEqualTo("req-1");
        assertThat(hitsOn("POST /fal-ai/nano-banana")).isEqualTo(3);
    }

    @Test
    void theResultReturnsItsResponseHeadersWithTheBody() {
        route(RESULT_ROUTE, hit -> new Reply(200, "{\"images\":[]}", Map.of("x-fal-billable-units", "4")));

        FalResult result = ok(fal.result(job));

        assertThat(result.headers().get("x-fal-billable-units")).containsExactly("4");
        assertThat(result.header("X-Fal-Billable-Units")).contains("4");
    }

    @Test
    void aJobStillInProgressWhenTheDeadlinePassesIsATimeout() {
        route(STATUS_ROUTE, hit -> Reply.of(200, status("IN_PROGRESS")));
        route(RESULT_ROUTE, hit -> Reply.of(200, "{}"));

        VendorFailure failure = failure(fal.poll(job, POLL, FAR));

        assertThat(failure.reason()).isEqualTo(Reason.TIMEOUT);
        assertThat(waits).hasSize(200);
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(199);
        assertThat(hitsOn(RESULT_ROUTE)).isZero();
    }

    @Test
    void noStatusIsReadOnceTheDeadlineHasPassedDuringTheWait() {
        route(STATUS_ROUTE, hit -> Reply.of(200, status("IN_PROGRESS")));

        VendorFailure failure = failure(fal.poll(job, POLL, Duration.ofSeconds(7)));

        assertThat(failure.reason()).isEqualTo(Reason.TIMEOUT);
        assertThat(waits).containsExactly(POLL, POLL, POLL);
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(2);
    }

    @Test
    void aPollStopsOnTheFirstNonTransientStatusFailure() {
        route(STATUS_ROUTE, hit -> Reply.of(429, "slow"));

        assertThat(failure(fal.poll(job, POLL, FAR)).reason()).isEqualTo(Reason.RATE_LIMITED);
        assertThat(hitsOn(STATUS_ROUTE)).isEqualTo(1);
    }

    @Test
    void aSyncRunPostsToTheSyncBaseAndReturnsTheResult() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> Reply.of(200, "{\"images\":[{\"url\":\"https://x/y.png\"}]}"));

        FalResult result = ok(fal.run("fal-ai/imagen4/preview/fast", BODY, Duration.ofSeconds(60)));

        assertThat(result.body().path("images").size()).isEqualTo(1);
        assertThat(seenBodies).containsExactly(BODY);
        assertThat(seenAuthorization).containsExactly("Key " + API_KEY);
    }

    @Test
    void aSyncRunThatOutlastsItsDeadlineIsATimeout() {
        route("POST /fal-ai/imagen4/preview/fast", hit -> null);

        long started = System.nanoTime();
        VendorFailure failure = failure(fal.run("fal-ai/imagen4/preview/fast", BODY, Duration.ofMillis(300)));

        assertThat(failure.reason()).isEqualTo(Reason.TIMEOUT);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        assertThat(hitsOn("POST /fal-ai/imagen4/preview/fast")).isEqualTo(1);
    }

    @Test
    void aSubmitAnswerWithoutARequestIdIsRejected() {
        route("POST /fal-ai/nano-banana", hit -> Reply.of(200, "{\"status\":\"IN_QUEUE\"}"));

        assertThat(failure(fal.submit(MODEL, BODY)).reason()).isEqualTo(Reason.VENDOR_REJECTED);
    }

    @Test
    void aStatusUrlOnAnotherHostIsRefusedWithoutARequest() {
        Job foreign = new Job("req-1", "http://other.example/fal-ai/nano-banana/requests/req-1/status",
                "http://other.example/fal-ai/nano-banana/requests/req-1");

        VendorFailure failure = failure(fal.status(foreign));

        assertThat(failure.reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(hits).isEmpty();
    }

    @Test
    void aModelIdThatCouldEscapeThePathIsAnIllegalArgument() {
        assertThatIllegalArgumentException().isThrownBy(() -> fal.submit("../admin", BODY));
        assertThatIllegalArgumentException().isThrownBy(() -> fal.submit("fal-ai/x?key=1", BODY));
    }

    @Test
    void theFalKeyNeverReachesAFailureDetailOrTheLog(CapturedOutput output) {
        route("POST /fal-ai/nano-banana", hit -> Reply.of(401, "{\"detail\":\"Key " + API_KEY + " is invalid\"}"));

        VendorFailure failure = failure(fal.submit(MODEL, BODY));

        assertThat(failure.reason()).isEqualTo(Reason.NOT_CONFIGURED);
        assertThat(output.getAll()).contains("vendor call failed");
        assertThat(failure.detail() + output.getAll()).doesNotContain(API_KEY);
    }

    @Test
    void coversConstructorValidationMalformedResponsesStatesAndInterrupts() {
        assertThatIllegalArgumentException().isThrownBy(() -> new FalClient(new VendorHttp(), null));
        assertThatIllegalArgumentException().isThrownBy(() -> new FalClient(new VendorHttp(), "   "));
        assertThat(new FalClient(new VendorHttp(), API_KEY)).isNotNull();
        assertThatIllegalArgumentException().isThrownBy(() -> fal.submit(null, BODY));

        route("POST /fal-ai/nano-banana", hit -> switch (hit) {
            case 1 -> Reply.of(200, "not-json");
            case 2 -> Reply.of(200, "[1,2]");
            case 3 -> Reply.of(200, "{\"request_id\":\"r1\",\"status_url\":\"\"}");
            default -> Reply.of(200, "{\"request_id\":\"r1\",\"status_url\":\"http://127.0.0.1/s\",\"response_url\":\"\"}");
        });
        assertThat(failure(fal.submit(MODEL, BODY)).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure(fal.submit(MODEL, BODY)).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure(fal.submit(MODEL, BODY)).reason()).isEqualTo(Reason.VENDOR_REJECTED);
        assertThat(failure(fal.submit(MODEL, BODY)).reason()).isEqualTo(Reason.VENDOR_REJECTED);

        route(STATUS_ROUTE, hit -> switch (hit) {
            case 1 -> Reply.of(200, status("IN_QUEUE"));
            default -> Reply.of(200, "{\"status\":\"FAILED\",\"error\":\"boom details\"}");
        });
        assertThat(ok(fal.status(job))).isEqualTo(JobState.IN_QUEUE);
        VendorFailure failedWithError = failure(fal.status(job));
        assertThat(failedWithError.detail()).contains("boom details");

        route(RESULT_ROUTE, hit -> Reply.of(422, "{not-json"));
        assertThat(failure(fal.result(job, 1)).reason()).isEqualTo(Reason.NO_RESULT);

        FalResult emptyHeaders = new FalResult(null, Map.of("x-empty", List.of()));
        assertThat(emptyHeaders.header("x-empty")).isEmpty();
        assertThat(emptyHeaders.header("x-missing")).isEmpty();

        VendorHttp http = new VendorHttp(Set.of("http"), this::sleep);
        FalClient interrupting = new FalClient(http, API_KEY, new Settings(base, base, Duration.ofSeconds(30)),
                clock, wait -> {
                    throw new InterruptedException("stop");
                });
        assertThat(failure(interrupting.poll(job, POLL, FAR)).reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(Thread.interrupted()).isTrue();

        route(RESULT_ROUTE, hit -> Reply.of(422, "{\"detail\":\"not ready\"}"));
        assertThat(failure(interrupting.result(job, 1)).reason()).isEqualTo(Reason.VENDOR_UNAVAILABLE);
        assertThat(Thread.interrupted()).isTrue();

        route("POST /fal-ai/nano-banana", hit -> Reply.of(422, "{\"detail\":\"plain\"}"));
        assertThat(failure(fal.submit(MODEL, BODY, 1)).reason()).isEqualTo(Reason.VENDOR_REJECTED);

        route(STATUS_ROUTE, hit -> {
            clock.advance(Duration.ofSeconds(5));
            return Reply.of(200, status("IN_PROGRESS"));
        });
        assertThat(failure(fal.poll(job, POLL, Duration.ofSeconds(6), 1)).reason()).isEqualTo(Reason.TIMEOUT);
    }
}

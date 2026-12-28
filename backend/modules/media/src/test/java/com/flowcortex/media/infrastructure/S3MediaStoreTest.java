package com.flowcortex.media.infrastructure;

import static com.flowcortex.media.EnglishBundle.english;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.media.application.MediaProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * The presigned upload URL, signed offline: what it binds and where it points. Whether the store
 * then enforces it is {@code UploadsEndpointIT}'s job. Also the bound on the server's own calls.
 */
class S3MediaStoreTest {

    private final S3MediaStore store = new S3MediaStore(properties("http://minio:9000", Duration.ofSeconds(5),
            Duration.ofSeconds(2)));

    private static MediaProperties properties(String endpoint, Duration apiCallTimeout,
            Duration apiCallAttemptTimeout) {
        return properties(endpoint, apiCallTimeout, apiCallAttemptTimeout, Duration.ofMinutes(2));
    }

    private static MediaProperties properties(String endpoint, Duration apiCallTimeout,
            Duration apiCallAttemptTimeout, Duration copyTimeout) {
        return new MediaProperties(true, Duration.ofMinutes(30),
                Map.ofEntries(
                        Map.entry("probe", Duration.ofMinutes(5)),
                        Map.entry("extract_audio", Duration.ofMinutes(10)),
                        Map.entry("align_audio", Duration.ofMinutes(10)),
                        Map.entry("render_video", Duration.ofMinutes(10)),
                        Map.entry("separate_audio", Duration.ofMinutes(15)),
                        Map.entry("fetch_video", Duration.ofMinutes(10)),
                        Map.entry("compose_dub", Duration.ofMinutes(15)),
                        Map.entry("inspect", Duration.ofMinutes(10)),
                        Map.entry("contact_sheet", Duration.ofMinutes(10)),
                        Map.entry("detect_shots", Duration.ofMinutes(10)),
                        Map.entry("still", Duration.ofMinutes(15)),
                        Map.entry("flip", Duration.ofMinutes(15)),
                        Map.entry("reframe", Duration.ofMinutes(15)),
                        Map.entry("derive", Duration.ofMinutes(15)),
                        Map.entry("grade_match", Duration.ofMinutes(15)),
                        Map.entry("concat_video", Duration.ofMinutes(15)),
                        Map.entry("caption_burn", Duration.ofMinutes(15)),
                        Map.entry("clean_overlay", Duration.ofMinutes(10)),
                        Map.entry("transcribe", Duration.ofMinutes(5)),
                        Map.entry("hear_speech", Duration.ofMinutes(2)),
                        Map.entry("clip_frames", Duration.ofMinutes(2)),
                        Map.entry("compose_sales_dub", Duration.ofMinutes(10)),
                        Map.entry("timeline_audio", Duration.ofMinutes(5))),
                Duration.ofMinutes(20),
                Duration.ofMinutes(2), Duration.ofMinutes(5),
                Duration.ofMinutes(10), Duration.ofMinutes(15),
                Duration.ofMinutes(15),

                new MediaProperties.Upload(524_288_000L, 104_857_600L, 10_485_760L, List.of("mp4"), List.of("jpg"),
                        Duration.ofMinutes(15), new MediaProperties.Upload.ContentCheck(true)),
                new MediaProperties.S3(endpoint, "http://localhost:9000", "us-east-1", true,
                        "flowcortex-uploads", "flowcortex-media", "backend-key", "backend-secret-value",
                        apiCallTimeout, apiCallAttemptTimeout, copyTimeout));
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Test
    void aLinkForADayIsTheSameFromTwoServersAndAnotherTheNextDay() {
        Instant day = Instant.parse("2026-12-27T17:00:00Z");
        Duration life = Duration.ofHours(25);
        try (S3MediaStore other = new S3MediaStore(properties("http://minio:9000", Duration.ofSeconds(5),
                Duration.ofSeconds(2)))) {
            S3MediaStore.PresignedGet get = store.presignGetForDay("flowcortex-media", "films/a b.mp4", "inline",
                    day, life);

            assertThat(other.presignGetForDay("flowcortex-media", "films/a b.mp4", "inline", day, life))
                    .isEqualTo(get);
            assertThat(get.expiresAt()).isEqualTo(day.plus(life));
            assertThat(get.url())
                    .startsWith("http://localhost:9000/flowcortex-media/films/a%20b.mp4?")
                    .contains("X-Amz-Date=20261227T170000Z", "X-Amz-Expires=90000");
            assertThat(other.presignGetForDay("flowcortex-media", "films/a b.mp4", "inline",
                    day.plus(Duration.ofDays(1)), life).url()).isNotEqualTo(get.url());
        }
    }

    @Test
    void aStoreThatAcceptsTheConnectionButNeverAnswersFailsTheCallWithinTheApiCallTimeout() throws IOException {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                S3MediaStore hanging = new S3MediaStore(properties("http://127.0.0.1:" + silent.getLocalPort(),
                        Duration.ofSeconds(2), Duration.ofMillis(500)))) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> hanging.headBucket("flowcortex-media"))
                    .isInstanceOfAny(ApiCallTimeoutException.class, ApiCallAttemptTimeoutException.class);

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        }
    }

    /** A one-route stand-in for the store: answers every request with {@code status} and {@code body}. */
    private static HttpServer fakeStore(int status, String body, Map<String, String> requestHeaders)
            throws IOException {
        return fakeStore(status, body, requestHeaders, Duration.ZERO);
    }

    /** As above, answering each request only after {@code delay}. */
    private static HttpServer fakeStore(int status, String body, Map<String, String> requestHeaders, Duration delay)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(delay.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.getRequestHeaders().forEach((name, values) ->
                    requestHeaders.put(name.toLowerCase(java.util.Locale.ROOT), String.join(",", values)));
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/xml");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static S3MediaStore storeAt(HttpServer server) {
        return new S3MediaStore(properties("http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofSeconds(5), Duration.ofSeconds(2)));
    }

    @Test
    void aRunInputCopyIsTaggedForRetentionInsteadOfInheritingTheUploadsTags() throws IOException {
        Map<String, String> headers = new ConcurrentHashMap<>();
        HttpServer server = fakeStore(200, "<CopyObjectResult><ETag>\"etag\"</ETag>"
                + "<LastModified>2026-10-14T10:00:00.000Z</LastModified></CopyObjectResult>", headers);
        try (S3MediaStore local = storeAt(server)) {
            local.copy("flowcortex-uploads", "owner/upload", "flowcortex-media", "runs/r/inputs/image_1");
        } finally {
            server.stop(0);
        }

        assertThat(headers).containsEntry("x-amz-tagging", "flowcortex-retention=run-input")
                .containsEntry("x-amz-tagging-directive", "REPLACE")
                .containsEntry("x-amz-copy-source", "flowcortex-uploads/owner/upload");
    }

    @Test
    void anAttachmentCopyCarriesTheRetentionTheCallerNames() throws IOException {
        Map<String, String> headers = new ConcurrentHashMap<>();
        HttpServer server = fakeStore(200, "<CopyObjectResult><ETag>\"etag\"</ETag>"
                + "<LastModified>2026-10-14T10:00:00.000Z</LastModified></CopyObjectResult>", headers);
        try (S3MediaStore local = storeAt(server)) {
            local.copy("flowcortex-uploads", "owner/upload", "flowcortex-media", "support/r/m/1", "support-pending");
        } finally {
            server.stop(0);
        }

        assertThat(headers).containsEntry("x-amz-tagging", "flowcortex-retention=support-pending")
                .containsEntry("x-amz-tagging-directive", "REPLACE");
    }

    @Test
    void anObjectWrittenWithARetentionCarriesOnlyThatTag() throws IOException {
        Map<String, String> headers = new ConcurrentHashMap<>();
        HttpServer server = fakeStore(200, "", headers);
        try (S3MediaStore local = storeAt(server)) {
            local.put("flowcortex-media", "runs/r/inputs/image_1", "image/png", new byte[] {1, 2, 3},
                    S3MediaStore.RUN_INPUT_RETENTION);
        } finally {
            server.stop(0);
        }

        assertThat(headers).containsEntry("x-amz-tagging", "flowcortex-retention=run-input")
                .containsEntry("content-type", "image/png");
    }

    @Test
    void retaggingReplacesTheObjectsTagSetWithTheNamedRetention() throws IOException {
        List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try (S3MediaStore local = storeAt(server)) {
            local.retag("flowcortex-media", "support/r/m/1", "support-attachment");
        } finally {
            server.stop(0);
        }

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request).startsWith("PUT /flowcortex-media/support/r/m/1?tagging");
            assertThat(request).contains("<Key>flowcortex-retention</Key>")
                    .contains("<Value>support-attachment</Value>");
        });
    }

    @Test
    void onlyASourceThatVanishedBeforeTheCopyIsRefusedAsAnUploadToRepeat() throws IOException {
        HttpServer missing = fakeStore(404, "<Error><Code>NoSuchKey</Code>"
                + "<Message>The specified key does not exist.</Message></Error>", new ConcurrentHashMap<>());
        try (S3MediaStore local = storeAt(missing)) {
            assertThatThrownBy(() -> local.copy("flowcortex-uploads", "owner/upload", "flowcortex-media",
                    "runs/r/inputs/image_1"))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadIds");
                        assertThat(english(e.detail())).isEqualTo("Upload the file again");
                    });
        } finally {
            missing.stop(0);
        }

        HttpServer denied = fakeStore(403, "<Error><Code>AccessDenied</Code><Message>Access Denied.</Message></Error>",
                new ConcurrentHashMap<>());
        try (S3MediaStore local = storeAt(denied)) {
            assertThatThrownBy(() -> local.copy("flowcortex-uploads", "owner/upload", "flowcortex-media",
                    "runs/r/inputs/image_1"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("backend store policy")
                    .hasCauseInstanceOf(S3Exception.class);
            assertThatThrownBy(() -> local.copyWithoutTags("flowcortex-media", "runs/a/steps/1/x", "flowcortex-media",
                    "runs/b/steps/1/attempts/1/x"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(S3Exception.class);
        } finally {
            denied.stop(0);
        }
    }

    @Test
    void aRunInputCopyOutlivesTheApiCallTimeoutsUpToItsOwnCopyTimeoutWhileOtherCallsDoNot() throws IOException {
        HttpServer slow = fakeStore(200, "<CopyObjectResult><ETag>\"etag\"</ETag>"
                + "<LastModified>2026-10-14T10:00:00.000Z</LastModified></CopyObjectResult>",
                new ConcurrentHashMap<>(), Duration.ofMillis(700));
        try (S3MediaStore local = new S3MediaStore(properties("http://127.0.0.1:" + slow.getAddress().getPort(),
                Duration.ofMillis(400), Duration.ofMillis(200), Duration.ofSeconds(5)))) {
            local.copy("flowcortex-uploads", "owner/upload", "flowcortex-media", "runs/r/inputs/media");

            assertThatThrownBy(() -> local.headBucket("flowcortex-media"))
                    .isInstanceOfAny(ApiCallTimeoutException.class, ApiCallAttemptTimeoutException.class);
        } finally {
            slow.stop(0);
        }

        HttpServer slower = fakeStore(200, "<CopyObjectResult/>", new ConcurrentHashMap<>(), Duration.ofSeconds(2));
        try (S3MediaStore local = new S3MediaStore(properties("http://127.0.0.1:" + slower.getAddress().getPort(),
                Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMillis(500)))) {
            assertThatThrownBy(() -> local.copy("flowcortex-uploads", "owner/upload", "flowcortex-media",
                    "runs/r/inputs/media"))
                    .isInstanceOfAny(ApiCallTimeoutException.class, ApiCallAttemptTimeoutException.class);
        } finally {
            slower.stop(0);
        }
    }

    private static Map<String, String> query(URI url) {
        return Arrays.stream(url.getRawQuery().split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
    }

    @Test
    void theUploadUrlPointsAtThePublicEndpointAndTheServerChosenKey() {
        S3MediaStore.PresignedPut put = store.presignPut("flowcortex-uploads", "owner-1/upload-1", "video/mp4", 16L,
                Duration.ofMinutes(15));

        URI url = URI.create(put.url());
        assertThat(url.getScheme() + "://" + url.getAuthority()).isEqualTo("http://localhost:9000");
        assertThat(url.getPath()).isEqualTo("/flowcortex-uploads/owner-1/upload-1");
        assertThat(query(url)).containsEntry("X-Amz-Expires", "900");
        assertThat(put.expiresAt()).isBetween(Instant.now().plus(Duration.ofMinutes(14)),
                Instant.now().plus(Duration.ofMinutes(15)));
    }

    @Test
    void theContentTypeAndTheByteCountAreSignedAndOnlyTheTypeIsHandedToTheBrowser() {
        S3MediaStore.PresignedPut put = store.presignPut("flowcortex-uploads", "owner-1/upload-1", "video/mp4", 16L,
                Duration.ofMinutes(15));

        List<String> signed = List.of(query(URI.create(put.url())).get("X-Amz-SignedHeaders").split(";"));
        assertThat(signed).contains("content-type", "host", "content-length");
        assertThat(put.headers()).containsExactly(Map.entry("Content-Type", "video/mp4"));
    }

    /** A store on a loopback port that records each request and answers with {@code status}. */
    private static HttpServer fakeStore(int status, List<String> requests) throws IOException {
        HttpServer fake = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fake.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                    + exchange.getRequestHeaders().getFirst("Content-Type") + " "
                    + new String(body, StandardCharsets.UTF_8));
            exchange.getResponseHeaders().add("ETag", "\"e1\"");
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        fake.start();
        return fake;
    }

    @Test
    void anObjectIsWrittenAtTheGivenKeyWithItsTypeAndBytes() throws IOException {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer fake = fakeStore(200, requests);
        try (S3MediaStore local = new S3MediaStore(properties("http://127.0.0.1:" + fake.getAddress().getPort(),
                Duration.ofSeconds(5), Duration.ofSeconds(2)))) {

            local.put("flowcortex-uploads", "runs/r/steps/7/voice-manifest.json", "application/json",
                    "{\"voice\":\"Kore\"}".getBytes(StandardCharsets.UTF_8));
        } finally {
            fake.stop(0);
        }

        assertThat(requests).singleElement().satisfies(request -> assertThat(request)
                .startsWith("PUT /flowcortex-uploads/runs/r/steps/7/voice-manifest.json application/json ")
                .contains("{\"voice\":\"Kore\"}"));
    }

    @Test
    void aWriteTheStoreRefusesFails() throws IOException {
        HttpServer fake = fakeStore(403, new CopyOnWriteArrayList<>());
        try (S3MediaStore local = new S3MediaStore(properties("http://127.0.0.1:" + fake.getAddress().getPort(),
                Duration.ofSeconds(5), Duration.ofSeconds(2)))) {

            assertThatThrownBy(() -> local.put("flowcortex-uploads", "runs/r/steps/7/voice.wav", "audio/wav",
                    new byte[] {1, 2, 3}))
                    .isInstanceOf(SdkException.class);
        } finally {
            fake.stop(0);
        }
    }

    @Test
    void aPresignedPutPrintsWithoutItsUrl() {
        S3MediaStore.PresignedPut put = store.presignPut("flowcortex-uploads", "owner-1/upload-1", "video/mp4", 16L,
                Duration.ofMinutes(15));

        assertThat(put.toString()).doesNotContain("X-Amz-", "localhost:9000", "owner-1/upload-1")
                .contains("Content-Type");
    }

    @Test
    void presignGetIncludesContentDispositionAndRedactsToString() {
        S3MediaStore.PresignedGet get = store.presignGet("flowcortex-media", "runs/r/out.mp4",
                "attachment; filename=\"out.mp4\"", Duration.ofMinutes(10));

        URI url = URI.create(get.url());
        assertThat(url.getPath()).isEqualTo("/flowcortex-media/runs/r/out.mp4");
        assertThat(query(url)).containsEntry("response-content-disposition", "attachment; filename=\"out.mp4\"");
        assertThat(get.toString()).doesNotContain("X-Amz-", "localhost:9000", "runs/r/out.mp4");
    }

    @Test
    void openReadHeadAndReadPrefixWorkAgainstStoreAndHandleMissingKeys() throws IOException {
        HttpServer ok = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        ok.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = "hello-world".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/xml");
            if ("HEAD".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().add("Content-Length", String.valueOf(bytes.length));
                exchange.sendResponseHeaders(200, -1);
            } else {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        ok.start();
        try (S3MediaStore local = storeAt(ok)) {
            try (var in = local.open("flowcortex-media", "k")) {
                assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("hello-world");
            }
            assertThat(new String(local.read("flowcortex-media", "k", 10), StandardCharsets.UTF_8))
                    .isEqualTo("hello-world");
            assertThat(local.head("flowcortex-media", "k")).hasValueSatisfying(meta -> {
                assertThat(meta.size()).isEqualTo(11L);
                assertThat(meta.contentType()).isEqualTo("application/xml");
            });
            assertThat(local.readPrefix("flowcortex-media", "k", 5))
                    .hasValueSatisfying(bytes -> assertThat(new String(bytes, StandardCharsets.UTF_8))
                            .isEqualTo("hello-world"));
        } finally {
            ok.stop(0);
        }

        HttpServer missing = fakeStore(404, "<Error><Code>NoSuchKey</Code></Error>", new ConcurrentHashMap<>());
        try (S3MediaStore local = storeAt(missing)) {
            assertThat(local.head("flowcortex-media", "missing")).isEmpty();
            assertThat(local.readPrefix("flowcortex-media", "missing", 5)).isEmpty();
            assertThatThrownBy(() -> local.read("flowcortex-media", "missing", 5))
                    .isInstanceOf(UploadRejectedException.class);
            assertThatThrownBy(() -> local.copyWithoutTags("flowcortex-media", "missing", "flowcortex-media", "dst"))
                    .isInstanceOf(UploadRejectedException.class);
        } finally {
            missing.stop(0);
        }
    }

    @Test
    void non403CopyFailureRethrowsS3ExceptionAndBlankCredentialsOrEndpointConstruct() throws IOException {
        HttpServer serverError = fakeStore(500, "<Error><Code>InternalError</Code></Error>", new ConcurrentHashMap<>());
        try (S3MediaStore local = storeAt(serverError)) {
            assertThatThrownBy(() -> local.copy("flowcortex-uploads", "src", "flowcortex-media", "dst"))
                    .isInstanceOf(S3Exception.class);
        } finally {
            serverError.stop(0);
        }

        MediaProperties base = properties("http://minio:9000", Duration.ofSeconds(5), Duration.ofSeconds(2));
        MediaProperties blankCreds = new MediaProperties(true, Duration.ofMinutes(30), base.maxRuntime(),
                Duration.ofMinutes(20), Duration.ofMinutes(2), Duration.ofMinutes(5),
                Duration.ofMinutes(10), Duration.ofMinutes(15), Duration.ofMinutes(15),
                base.upload(),
                new MediaProperties.S3("", "  ", "us-east-1", true,
                        "flowcortex-uploads", "flowcortex-media", "", "",
                        Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(10)));
        try (S3MediaStore local = new S3MediaStore(blankCreds)) {
            assertThat(local).isNotNull();
        }
    }
}

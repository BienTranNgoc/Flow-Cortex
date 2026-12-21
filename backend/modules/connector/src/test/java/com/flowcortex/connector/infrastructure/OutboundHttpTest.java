package com.flowcortex.connector.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class OutboundHttpTest {

    private static final ProxySelector DIRECT = new ProxySelector() {
        @Override
        public List<Proxy> select(URI uri) {
            return List.of(Proxy.NO_PROXY);
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
        }
    };

    private HttpServer server;
    private URI baseUri;
    private OutboundHttp http;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        baseUri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        http = new OutboundHttp(DIRECT, Duration.ofMillis(5));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void route(String path, HttpHandler handler) {
        server.createContext(path, handler);
    }

    private static void respond(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
        }
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    @Test
    void executeSendsHeadersAndBodyAndReadsResponse() {
        AtomicReference<String> receivedHeader = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();
        route("/echo", exchange -> {
            receivedHeader.set(exchange.getRequestHeaders().getFirst("X-Custom"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 201, "application/json", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        });

        OutboundHttp.Request request = new OutboundHttp.Request(HttpMethod.POST, baseUri.resolve("/echo"),
                Map.of("X-Custom", "v1"), "hello".getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(5));
        OutboundHttp.Response response = http.execute("test", request);

        assertThat(receivedHeader.get()).isEqualTo("v1");
        assertThat(receivedBody.get()).isEqualTo("hello");
        assertThat(response.status()).isEqualTo(201);
        assertThat(response.contentType()).isEqualTo("application/json");
        assertThat(response.body()).isEqualTo("{\"ok\":true}");
        assertThat(response.truncated()).isFalse();
        assertThat(response.retryAfter()).isNull();
        assertThat(request.toString()).isEqualTo("Request[POST]");
    }

    @Test
    void executeNeverFollowsRedirectsAndReturnsErrorStatusesAsValues() {
        route("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location", baseUri.resolve("/target").toString());
            respond(exchange, 302, "text/plain", new byte[0]);
        });
        route("/error", exchange -> respond(exchange, 404, "text/plain", "missing".getBytes(StandardCharsets.UTF_8)));

        OutboundHttp.Response redirected = http.execute("test", new OutboundHttp.Request(HttpMethod.GET,
                baseUri.resolve("/redirect"), Map.of(), null, Duration.ofSeconds(5)));
        OutboundHttp.Response notFound = http.execute("test", new OutboundHttp.Request(HttpMethod.GET,
                baseUri.resolve("/error"), Map.of(), null, Duration.ofSeconds(5)));

        assertThat(redirected.status()).isEqualTo(302);
        assertThat(notFound.status()).isEqualTo(404);
        assertThat(notFound.body()).isEqualTo("missing");
    }

    @Test
    void executeParsesRetryAfterHeaderAndCapsAtOneDay() {
        route("/retry-valid", exchange -> {
            exchange.getResponseHeaders().set("Retry-After", " 12 ");
            respond(exchange, 429, "text/plain", "slow".getBytes(StandardCharsets.UTF_8));
        });
        route("/retry-huge", exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "999999");
            respond(exchange, 429, "text/plain", "slow".getBytes(StandardCharsets.UTF_8));
        });
        route("/retry-neg", exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "-5");
            respond(exchange, 429, "text/plain", "slow".getBytes(StandardCharsets.UTF_8));
        });
        route("/retry-date", exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "Wed, 21 Oct 2026 07:28:00 GMT");
            respond(exchange, 429, "text/plain", "slow".getBytes(StandardCharsets.UTF_8));
        });

        assertThat(http.execute("test", get("/retry-valid")).retryAfter()).isEqualTo(Duration.ofSeconds(12));
        assertThat(http.execute("test", get("/retry-huge")).retryAfter()).isEqualTo(Duration.ofSeconds(86_400));
        assertThat(http.execute("test", get("/retry-neg")).retryAfter()).isNull();
        assertThat(http.execute("test", get("/retry-date")).retryAfter()).isNull();
    }

    @Test
    void executeTruncatesBodiesOverCharacterAndByteLimits() {
        route("/many-chars", exchange -> respond(exchange, 200, "text/plain",
                "a".repeat(OutboundHttp.MAX_BODY_CHARS + 50).getBytes(StandardCharsets.UTF_8)));
        route("/many-bytes", exchange -> respond(exchange, 200, "text/plain",
                "a".repeat(OutboundHttp.MAX_BODY_BYTES + 10).getBytes(StandardCharsets.UTF_8)));

        OutboundHttp.Response overChars = http.execute("test", get("/many-chars"));
        OutboundHttp.Response overBytes = http.execute("test", get("/many-bytes"));

        assertThat(overChars.truncated()).isTrue();
        assertThat(overChars.body()).hasSize(OutboundHttp.MAX_BODY_CHARS);
        assertThat(overBytes.truncated()).isTrue();
        assertThat(overBytes.body()).hasSize(OutboundHttp.MAX_BODY_CHARS);
    }

    @Test
    void executeBytesRespectsMaxBytesAndReportsOverLimit() {
        byte[] payload = "0123456789".getBytes(StandardCharsets.UTF_8);
        route("/bin", exchange -> respond(exchange, 200, "application/octet-stream", payload));

        OutboundHttp.BytesResponse fits = http.executeBytes("test", get("/bin"), 10);
        OutboundHttp.BytesResponse over = http.executeBytes("test", get("/bin"), 5);

        assertThat(fits.status()).isEqualTo(200);
        assertThat(fits.contentType()).isEqualTo("application/octet-stream");
        assertThat(fits.body()).isEqualTo(payload);
        assertThat(fits.overLimit()).isFalse();
        assertThat(over.overLimit()).isTrue();
        assertThat(over.body()).hasSize(5);
        assertThat(over.toString()).isEqualTo("BytesResponse[status=200, bytes=5, overLimit=true]");
    }

    @Test
    void executeThrowsRetryableUpstreamUnavailableWhenConnectRefused() throws IOException {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            unusedPort = socket.getLocalPort();
        }
        URI secretUri = URI.create("http://127.0.0.1:" + unusedPort + "/botSECRET_TOKEN/getMe");

        assertThatThrownBy(() -> http.execute("telegram",
                new OutboundHttp.Request(HttpMethod.GET, secretUri, Map.of(), null, Duration.ofSeconds(2))))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE);
                    assertThat(ex.retryable()).isTrue();
                    assertThat(ex.getMessage()).doesNotContain("SECRET_TOKEN");
                });
    }

    @Test
    void executeDoesNotRetryAfterReadTimeoutAndMarksNonRetryable() {
        AtomicInteger attempts = new AtomicInteger();
        route("/slow", exchange -> {
            attempts.incrementAndGet();
            try {
                Thread.sleep(350);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "text/plain", "late".getBytes(StandardCharsets.UTF_8));
        });

        OutboundHttp.Request request = new OutboundHttp.Request(HttpMethod.GET, baseUri.resolve("/slow"),
                Map.of(), null, Duration.ofMillis(80));

        assertThatThrownBy(() -> http.execute("test", request))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE);
                    assertThat(ex.retryable()).isFalse();
                });
        assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    void executeStopsRetryingWhenInterruptedDuringRetryPause() throws IOException {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            unusedPort = socket.getLocalPort();
        }
        OutboundHttp slowPause = new OutboundHttp(DIRECT, Duration.ofSeconds(5));
        URI closed = URI.create("http://127.0.0.1:" + unusedPort + "/ping");

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> slowPause.execute("test",
                    new OutboundHttp.Request(HttpMethod.GET, closed, Map.of(), null, Duration.ofSeconds(2))))
                    .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                        assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE);
                        assertThat(ex.retryable()).isFalse();
                    });
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void selectorFromSystemPropertiesHandlesAbsentValidAndInvalidValues() {
        String prevHost = System.getProperty("https.proxyHost");
        String prevPort = System.getProperty("https.proxyPort");
        try {
            System.clearProperty("https.proxyHost");
            System.clearProperty("https.proxyPort");
            assertThat(OutboundHttp.selectorFromSystemProperties()).isSameAs(ProxySelector.getDefault());
            assertThat(new OutboundHttp()).isNotNull();

            System.setProperty("https.proxyHost", "   ");
            assertThat(OutboundHttp.selectorFromSystemProperties()).isSameAs(ProxySelector.getDefault());

            System.setProperty("https.proxyHost", "proxy.internal");
            ProxySelector defaultPort = OutboundHttp.selectorFromSystemProperties();
            assertThat(defaultPort.select(URI.create("https://example.com"))).singleElement()
                    .extracting(Proxy::address)
                    .isEqualTo(InetSocketAddress.createUnresolved("proxy.internal", 80));

            System.setProperty("https.proxyPort", " 8443 ");
            ProxySelector customPort = OutboundHttp.selectorFromSystemProperties();
            assertThat(customPort.select(URI.create("https://example.com"))).singleElement()
                    .extracting(Proxy::address)
                    .isEqualTo(InetSocketAddress.createUnresolved("proxy.internal", 8443));

            System.setProperty("https.proxyPort", "not-a-number");
            assertThatThrownBy(OutboundHttp::selectorFromSystemProperties)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("https.proxyPort");
        } finally {
            restoreProperty("https.proxyHost", prevHost);
            restoreProperty("https.proxyPort", prevPort);
        }
    }

    private OutboundHttp.Request get(String path) {
        return new OutboundHttp.Request(HttpMethod.GET, baseUri.resolve(path), Map.of(), null, Duration.ofSeconds(5));
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}

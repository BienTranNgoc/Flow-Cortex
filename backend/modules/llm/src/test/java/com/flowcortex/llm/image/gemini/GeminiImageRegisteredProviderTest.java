package com.flowcortex.llm.image.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.registry.ProbeCodes;
import com.flowcortex.llm.registry.ProbeResult;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The Gemini image provider's registry face: configuration, model keys and the admin test that sends nothing. */
class GeminiImageRegisteredProviderTest {

    private static final List<String> KEYS = List.of("nano-banana-2", "nano-banana-2-lite", "nano-banana-pro");

    private final AtomicInteger hits = new AtomicInteger();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private GeminiImageRegisteredProvider provider(String apiKey) {
        return new GeminiImageRegisteredProvider(new GeminiProperties(apiKey,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta"), null, null, null));
    }

    @Test
    void aMissingKeyNamesTheGeminiKeySetting() {
        assertThat(provider(" ").configStatus().configured()).isFalse();
        assertThat(provider(null).configStatus().missingSettings()).containsExactly("GEMINI_API_KEY");
        assertThat(provider("k-123456").configStatus().configured()).isTrue();
        assertThat(provider("k-123456").configStatus().missingSettings()).isEmpty();
    }

    @Test
    void acceptsExactlyItsOwnModelKeys() {
        GeminiImageRegisteredProvider provider = provider("k-123456");

        assertThat(KEYS).allMatch(provider::acceptsModelKey);
        assertThat(provider.acceptsModelKey("gemini-3-pro-image")).isFalse();
        assertThat(provider.acceptsModelKey("nano-banana")).isFalse();
        assertThat(provider.acceptsModelKey("ideogram")).isFalse();
        assertThat(provider.acceptsModelKey(null)).isFalse();
    }

    @Test
    void theAdminTestIsNotTestedAndSendsNothing() {
        ProbeResult configured = provider("k-123456").testModel("nano-banana-pro");
        ProbeResult liveCheck = provider("k-123456").liveCheck();

        assertThat(configured).isEqualTo(ProbeResult.notTested());
        assertThat(liveCheck).isEqualTo(ProbeResult.notTested());
        assertThat(hits).hasValue(0);
    }

    @Test
    void theAdminTestWithoutAKeyReportsTheMissingSettingAndSendsNothing() {
        ProbeResult result = provider("").testModel("nano-banana-pro");

        assertThat(result.tested()).isFalse();
        assertThat(result.code()).isEqualTo(ProbeCodes.MISSING_CONFIG);
        assertThat(result.missingSettings()).containsExactly("GEMINI_API_KEY");
        assertThat(hits).hasValue(0);
    }
}

package com.flowcortex.llm.gateway;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;

import com.flowcortex.llm.ark.ArkFiles;
import com.flowcortex.llm.ark.ArkModelPort;
import com.flowcortex.llm.ark.ArkProperties;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.gemini.GeminiModelPort;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import com.flowcortex.llm.ollama.OllamaModelPort;
import com.flowcortex.llm.ollama.OllamaProperties;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

/** Gateway fixtures shared by the vendor, cooldown, video and repair tests: a Gemini and an Ark stub server. */
final class GatewayFixture {

    static final String KEY = "fake-key-3c9e";
    static final String ARK_KEY = "ark-key-77d1";
    static final String GEMINI_BASE = "https://gemini.test/v1beta";
    static final String ARK_BASE = "https://ark.test/api/v3";
    static final String OLLAMA_BASE = "http://ollama.test/v1";
    static final String LITE = "gemini-3.5-flash-lite";
    static final String FLASH = "gemini-3.8-flash";
    static final String TTS = "gemini-3.8-flash-tts";
    static final String SEED = "seed-2-0-mini-260428";
    static final String DEEPSEEK = "deepseek-v4-1-flash-261017";
    static final String QWEN = "ollama/qwen2.5:3b";
    static final String SCHEMA = "{\"type\":\"ARRAY\",\"items\":{\"type\":\"STRING\"}}";

    final List<Duration> waits = new ArrayList<>();
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RestClient.Builder geminiBuilder = RestClient.builder();
    final MockRestServiceServer gemini = MockRestServiceServer.bindTo(geminiBuilder).build();
    private final RestClient.Builder arkBuilder = RestClient.builder();
    final MockRestServiceServer ark = MockRestServiceServer.bindTo(arkBuilder).build();
    private final RestClient.Builder ollamaBuilder = RestClient.builder();
    final MockRestServiceServer ollama = MockRestServiceServer.bindTo(ollamaBuilder).build();

    static GeminiProperties geminiProperties(String key, String base) {
        return new GeminiProperties(key, URI.create(base), Duration.ofSeconds(5), Duration.ofSeconds(20),
                Duration.ofSeconds(20));
    }

    /** One slot over {@code models}: {@code attempts} tries each, waits of one second between them. */
    static Slot slot(int attempts, Duration callTimeout, boolean reask, String... models) {
        List<Duration> retryWaits = new ArrayList<>();
        for (int i = 1; i < attempts; i++) {
            retryWaits.add(Duration.ofSeconds(10));
        }
        return new Slot(List.of(models), attempts, retryWaits, callTimeout, null, null, reask);
    }

    static GeminiSlotProperties slots(Map<String, Slot> slots) {
        return new GeminiSlotProperties(slots, null);
    }

    /** Gemini and Ark over their stub servers, Ollama unset; a blank key leaves that vendor unkeyed. */
    SlotGateway stubbed(GeminiSlotProperties slots, String geminiKey, String arkKey, CooldownGate cooldown,
            ArkFiles files) {
        return stubbed(slots, geminiKey, arkKey, "", cooldown, files);
    }

    /** All three vendors over their stub servers; a blank key or base URL leaves that vendor unkeyed. */
    SlotGateway stubbed(GeminiSlotProperties slots, String geminiKey, String arkKey, String ollamaBase,
            CooldownGate cooldown, ArkFiles files) {
        ModelPort geminiPort = new GeminiModelPort(geminiProperties(geminiKey, GEMINI_BASE), slots,
                timeout -> geminiBuilder.build());
        ModelPort arkPort = new ArkModelPort(new ArkProperties(arkKey, ARK_BASE, List.of()),
                timeout -> arkBuilder.build());
        ModelPort ollamaPort = new OllamaModelPort(new OllamaProperties(ollamaBase), timeout -> ollamaBuilder.build());
        return gateway(slots, geminiPort, arkPort, ollamaPort, cooldown, files);
    }

    /** Both vendors over real HTTP to one stub server; {@code readTimeout} is each client's own read bound. */
    SlotGateway overHttp(GeminiSlotProperties slots, String base, Duration readTimeout, CooldownGate cooldown,
            ArkFiles files) {
        Function<Duration, RestClient> client = timeout -> realClient(readTimeout);
        ModelPort geminiPort = new GeminiModelPort(geminiProperties(KEY, base + "/v1beta"), slots, client);
        ModelPort arkPort = new ArkModelPort(new ArkProperties(ARK_KEY, base + "/api/v3", List.of()), client);
        ModelPort ollamaPort = new OllamaModelPort(new OllamaProperties(""), client);
        return gateway(slots, geminiPort, arkPort, ollamaPort, cooldown, files);
    }

    private SlotGateway gateway(GeminiSlotProperties slots, ModelPort geminiPort, ModelPort arkPort,
            ModelPort ollamaPort, CooldownGate cooldown, ArkFiles files) {
        return new SlotGateway(slots,
                Map.of(ModelVendor.GEMINI, geminiPort, ModelVendor.ARK, arkPort, ModelVendor.OLLAMA, ollamaPort),
                waits::add, new SlotTelemetry(meters, ObservationRegistry.NOOP), models -> Map.of(), cooldown, files);
    }

    static RestClient realClient(Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().build());
        requests.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(requests).build();
    }

    ResponseActions expectGemini(String model) {
        return gemini.expect(requestTo(GEMINI_BASE + "/models/" + model + ":generateContent"))
                .andExpect(method(HttpMethod.POST));
    }

    ResponseActions expectArk() {
        return ark.expect(requestTo(ARK_BASE + "/chat/completions")).andExpect(method(HttpMethod.POST));
    }

    ResponseActions expectOllama() {
        return ollama.expect(requestTo(OLLAMA_BASE + "/chat/completions")).andExpect(method(HttpMethod.POST));
    }

    static String geminiAnswer(String text) {
        return geminiAnswer(text, "STOP", 0, 0);
    }

    static String geminiAnswer(String text, String finishReason, int inputTokens, int outputTokens) {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + quoted(text) + "}]},\"finishReason\":\""
                + finishReason + "\"}],\"usageMetadata\":{\"promptTokenCount\":" + inputTokens
                + ",\"candidatesTokenCount\":" + outputTokens + "}}";
    }

    static String arkAnswer(String content) {
        return "{\"model\":\"" + SEED + "\",\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":"
                + quoted(content) + "}}],\"usage\":{\"prompt_tokens\":0,\"completion_tokens\":0}}";
    }

    static String ollamaAnswer(String content) {
        return "{\"model\":\"qwen2.5:3b\",\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":"
                + quoted(content) + "}}],\"usage\":{\"prompt_tokens\":0,\"completion_tokens\":0}}";
    }

    static String quoted(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    /** A server whose handler answers each request with {@code answers[n]}, or stalls once they run out. */
    static final class StubServer implements AutoCloseable {

        final AtomicInteger requests = new AtomicInteger();
        private final CountDownLatch release = new CountDownLatch(1);
        private final HttpServer server;

        /** @param answers the body of each request in turn (200, JSON); a request after them stalls */
        StubServer(String... answers) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                int n = requests.getAndIncrement();
                try {
                    if (n < answers.length) {
                        byte[] body = answers[n].getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, body.length);
                        exchange.getResponseBody().write(body);
                    } else {
                        release.await(15, TimeUnit.SECONDS);
                    }
                } catch (InterruptedException | IOException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.start();
        }

        String base() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
        }
    }
}

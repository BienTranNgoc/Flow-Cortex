package com.flowcortex.llm.tts;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort.JsonAttempt;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The TTS port over a real local HTTP server: the request it sends and how each answer is classified. */
class TtsModelPortTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MODEL = "tts/vieneu-v3-turbo";
    private static final byte[] WAV = "RIFF....WAVEfmt fake".getBytes(StandardCharsets.US_ASCII);

    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<JsonNode> body = new AtomicReference<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    private String serve(int status, byte[] answer) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            if (status == 0) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(status, answer.length == 0 ? -1 : answer.length);
            if (answer.length > 0) {
                exchange.getResponseBody().write(answer);
            }
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private record Reply(int status, byte[] body) {
    }

    private final List<String> inputs = new CopyOnWriteArrayList<>();

    /** Answers the n-th request with the n-th reply and records each request's input text. */
    private String serveSequence(List<Reply> replies) throws IOException {
        AtomicInteger next = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            inputs.add(JSON.readTree(exchange.getRequestBody().readAllBytes()).path("input").asString());
            Reply reply = replies.get(Math.min(next.getAndIncrement(), replies.size() - 1));
            exchange.sendResponseHeaders(reply.status(), reply.body().length == 0 ? -1 : reply.body().length);
            if (reply.body().length > 0) {
                exchange.getResponseBody().write(reply.body());
            }
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** A real 16-bit PCM WAV: 44-byte header, then {@code dataBytes} bytes all equal to {@code fill}. */
    private static byte[] pcmWav(int rate, int channels, int dataBytes, int fill) {
        ByteBuffer buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
                .putShort((short) channels).putInt(rate).putInt(rate * channels * 2)
                .putShort((short) (channels * 2)).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataBytes);
        for (int i = 0; i < dataBytes; i++) {
            buffer.put((byte) fill);
        }
        return buffer.array();
    }

    private static String line(int index, int length) {
        String head = "L" + index + " ";
        return head + "x".repeat(length - head.length());
    }

    private static String joined(String... lines) {
        return String.join(LlmSlots.SPEECH_PAUSE, lines);
    }

    private static TtsModelPort port(String baseUrl, Duration timeout, int maxChars) {
        return new TtsModelPort(new TtsProperties(baseUrl, timeout, maxChars), readTimeout -> {
            JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().build());
            requests.setReadTimeout(readTimeout);
            return RestClient.builder().requestFactory(requests).build();
        });
    }

    @Test
    void longTextIsVoicedInOrderedPartsAndJoinedIntoOneWav() throws IOException {
        String base = serveSequence(List.of(new Reply(200, pcmWav(24_000, 1, 100, 1)),
                new Reply(200, pcmWav(24_000, 1, 200, 2)), new Reply(200, pcmWav(24_000, 1, 300, 3))));
        String text = joined(line(0, 410), line(1, 410), line(2, 410), line(3, 410), line(4, 410), line(5, 410));

        AttemptResult<LlmSpeechResult> result = port(base, Duration.ofSeconds(5), 1000)
                .sendSpeech("dub-speech", MODEL, text, "Trúc Ly");

        assertThat(inputs).hasSize(3);
        assertThat(inputs.get(0)).isEqualTo(line(0, 410) + ". " + line(1, 410));
        assertThat(inputs.get(1)).isEqualTo(line(2, 410) + ". " + line(3, 410));
        assertThat(inputs.get(2)).isEqualTo(line(4, 410) + ". " + line(5, 410));
        assertThat(inputs).noneMatch(input -> input.contains("<long pause>"));
        assertThat(result.failure()).isNull();
        byte[] wav = ((LlmSpeechResult.Spoken) result.result()).wav();
        ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(wav).hasSize(44 + 600);
        assertThat(header.getInt(4)).isEqualTo(36 + 600);
        assertThat(header.getInt(24)).isEqualTo(24_000);
        assertThat(header.getInt(40)).isEqualTo(600);
        for (int i = 0; i < 600; i++) {
            assertThat(wav[44 + i]).isEqualTo((byte) (i < 100 ? 1 : i < 300 ? 2 : 3));
        }
    }

    @Test
    void linesInOnePartAreJoinedByAPlainSentenceBreakNeverTheTag() throws IOException {
        String base = serveSequence(List.of(new Reply(200, pcmWav(24_000, 1, 10, 1))));

        port(base, Duration.ofSeconds(5), 1000).sendSpeech("s", MODEL, joined("Xin chào", "Mua ngay!"), "v");
        port(base, Duration.ofSeconds(5), 1000).sendSpeech("s", MODEL, joined("Một…", "“Hai.”", "Ba"), "v");
        port(base, Duration.ofSeconds(5), 1000).sendSpeech("s", MODEL, "Xin chào" + LlmSlots.SPEECH_PAUSE, "v");

        assertThat(inputs).containsExactly("Xin chào. Mua ngay!", "Một… “Hai.” Ba", "Xin chào");
        assertThat(inputs).noneMatch(input -> input.contains("<long pause>"));
    }

    @Test
    void aSingleLineOverTheCapIsSentAlone() throws IOException {
        String base = serveSequence(List.of(new Reply(200, pcmWav(24_000, 1, 10, 1))));
        String text = joined(line(0, 100), line(1, 1500), line(2, 100));

        AttemptResult<LlmSpeechResult> result = port(base, Duration.ofSeconds(5), 1000)
                .sendSpeech("s", MODEL, text, "v");

        assertThat(inputs).containsExactly(line(0, 100), line(1, 1500), line(2, 100));
        assertThat(result.failure()).isNull();
    }

    @Test
    void aFailedLaterPartFailsTheWholeCallWithThatOutcomeAndNoAudio() throws IOException {
        String base = serveSequence(List.of(new Reply(200, pcmWav(24_000, 1, 10, 1)),
                new Reply(503, "{}".getBytes(StandardCharsets.UTF_8))));
        String text = joined(line(0, 600), line(1, 600), line(2, 600));

        AttemptResult<LlmSpeechResult> result = port(base, Duration.ofSeconds(5), 1000)
                .sendSpeech("s", MODEL, text, "v");

        assertThat(result.failure()).isEqualTo(Kind.UPSTREAM);
        assertThat(result.status()).isEqualTo(503);
        assertThat(result.result()).isNull();
        assertThat(inputs).hasSize(2);
    }

    @Test
    void aPartWithAnotherAudioFormatIsUnusable() throws IOException {
        String base = serveSequence(List.of(new Reply(200, pcmWav(24_000, 1, 10, 1)),
                new Reply(200, pcmWav(16_000, 1, 10, 2))));
        String text = joined(line(0, 600), line(1, 600));

        AttemptResult<LlmSpeechResult> result = port(base, Duration.ofSeconds(5), 1000)
                .sendSpeech("s", MODEL, text, "v");

        assertThat(result.failure()).isEqualTo(Kind.UNUSABLE);
        assertThat(result.result()).isNull();
    }

    @Test
    void theCapBindsFromSettingsAndDefaultsTo1000() {
        assertThat(new TtsProperties("", null, 0).maxCharsPerRequest()).isEqualTo(1000);
        TtsProperties bound = new Binder(new MapConfigurationPropertySource(Map.of(
                "flowcortex.llm.tts.max-chars-per-request", "600")))
                .bindOrCreate("flowcortex.llm.tts", TtsProperties.class);
        assertThat(bound.maxCharsPerRequest()).isEqualTo(600);
    }

    private static TtsModelPort port(String baseUrl, Duration timeout) {
        return new TtsModelPort(new TtsProperties(baseUrl, timeout, 0), readTimeout -> {
            JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().build());
            requests.setReadTimeout(readTimeout);
            return RestClient.builder().requestFactory(requests).build();
        });
    }

    @Test
    void theDefaultsBindWithNoSettings() {
        TtsProperties bound = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("flowcortex.llm.tts", TtsProperties.class);

        assertThat(bound.hasBaseUrl()).isFalse();
        assertThat(bound.timeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(port("", bound.timeout()).keyed()).isFalse();
    }

    @Test
    void theBaseUrlAndTimeoutBind() {
        TtsProperties bound = new Binder(new MapConfigurationPropertySource(Map.of(
                "flowcortex.llm.tts.base-url", " http://tts:8000/ ", "flowcortex.llm.tts.timeout", "2m")))
                .bindOrCreate("flowcortex.llm.tts", TtsProperties.class);

        assertThat(bound.endpoint()).isEqualTo("http://tts:8000");
        assertThat(bound.timeout()).isEqualTo(Duration.ofMinutes(2));
        assertThat(port(bound.baseUrl(), bound.timeout()).keyed()).isTrue();
    }

    @Test
    void jsonRequestsAreRejectedSoTheSlotMovesOn() {
        JsonAttempt attempt = new JsonAttempt("s", MODEL, new LlmSlotRequest("s", null, "T", null, null), null,
                new Slot(List.of(MODEL), 1, List.of(), Duration.ofSeconds(10), null, null));

        AttemptResult<LlmJsonResult> result = port("http://127.0.0.1:1", Duration.ofSeconds(5)).sendJson(attempt);

        assertThat(result.failure()).isEqualTo(Kind.REJECTED);
        assertThat(result.result()).isNull();
    }

    @Test
    void speechPostsTheOpenAiStyleBodyAndReturnsTheWavBytes() throws IOException {
        String base = serve(200, WAV);

        AttemptResult<LlmSpeechResult> result = port(base, Duration.ofSeconds(5))
                .sendSpeech("dub-speech", MODEL, "Giảm 30% hôm nay", "Trúc Ly");

        assertThat(path.get()).isEqualTo("/v1/audio/speech");
        assertThat(contentType.get()).startsWith("application/json");
        assertThat(body.get().path("model").asString()).isEqualTo("vieneu-v3-turbo");
        assertThat(body.get().path("input").asString()).isEqualTo("Giảm 30% hôm nay");
        assertThat(body.get().path("voice").asString()).isEqualTo("Trúc Ly");
        assertThat(body.get().path("response_format").asString()).isEqualTo("wav");
        assertThat(result.failure()).isNull();
        assertThat(result.result()).isInstanceOfSatisfying(LlmSpeechResult.Spoken.class, spoken -> {
            assertThat(spoken.wav()).isEqualTo(WAV);
            assertThat(spoken.model()).isEqualTo(MODEL);
        });
    }

    @Test
    void aFourHundredIsARejection() throws IOException {
        AttemptResult<LlmSpeechResult> result = port(serve(400, "{}".getBytes(StandardCharsets.UTF_8)),
                Duration.ofSeconds(5)).sendSpeech("s", MODEL, "x", "v");

        assertThat(result.failure()).isEqualTo(Kind.REJECTED);
        assertThat(result.status()).isEqualTo(400);
    }

    @Test
    void aFiveHundredIsAnUpstreamFailureTheSlotRetries() throws IOException {
        AttemptResult<LlmSpeechResult> result = port(serve(503, "{}".getBytes(StandardCharsets.UTF_8)),
                Duration.ofSeconds(5)).sendSpeech("s", MODEL, "x", "v");

        assertThat(result.failure()).isEqualTo(Kind.UPSTREAM);
        assertThat(result.status()).isEqualTo(503);
    }

    @Test
    void anEmptyOrNonWavAnswerIsUnusable() throws IOException {
        AttemptResult<LlmSpeechResult> result = port(serve(200, "not a wav".getBytes(StandardCharsets.UTF_8)),
                Duration.ofSeconds(5)).sendSpeech("s", MODEL, "x", "v");

        assertThat(result.failure()).isEqualTo(Kind.UNUSABLE);
        assertThat(result.result()).isNull();
    }

    @Test
    void aStalledServerTimesOut() throws IOException {
        AttemptResult<LlmSpeechResult> result = port(serve(0, new byte[0]), Duration.ofMillis(300))
                .sendSpeech("s", MODEL, "x", "v");

        assertThat(result.failure()).isEqualTo(Kind.TIMEOUT);
    }

    @Test
    void aRefusedConnectionIsUnreachable() {
        AttemptResult<LlmSpeechResult> result = port("http://127.0.0.1:9", Duration.ofSeconds(5))
                .sendSpeech("s", MODEL, "x", "v");

        assertThat(result.failure()).isEqualTo(Kind.UNREACHABLE);
    }
}

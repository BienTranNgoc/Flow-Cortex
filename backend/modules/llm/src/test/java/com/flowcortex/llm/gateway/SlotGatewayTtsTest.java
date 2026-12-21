package com.flowcortex.llm.gateway;

import static com.flowcortex.llm.gateway.GatewayFixture.slot;
import static com.flowcortex.llm.gateway.GatewayFixture.slots;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.tts.TtsModelPort;
import com.flowcortex.llm.tts.TtsProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.test.web.client.response.MockRestResponseCreators;
import org.springframework.web.client.RestClient;

/** A speech slot that lists only {@code tts/} models: speakable without a Gemini key, never with no base URL. */
class SlotGatewayTtsTest {

    private static final String BASE = "http://tts.test:8000";
    private static final String MODEL = "tts/vieneu-v3-turbo";
    private static final byte[] WAV = "RIFF....WAVEfmt fake".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    private final AtomicInteger jsonAttemptsOnTts = new AtomicInteger();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer tts = MockRestServiceServer.bindTo(builder).build();

    private SlotGateway gateway(String ttsBase, String... models) {
        GatewayFixture fx = new GatewayFixture();
        var properties = slots(Map.of("dub-speech", slot(1, Duration.ofSeconds(30), false, models)));
        ModelPort gemini = new com.flowcortex.llm.gemini.GeminiModelPort(
                GatewayFixture.geminiProperties("", GatewayFixture.GEMINI_BASE), properties, t -> builder.build());
        TtsModelPort real = new TtsModelPort(new TtsProperties(ttsBase, Duration.ofSeconds(30), 0),
                timeout -> builder.build());
        ModelPort ttsPort = new ModelPort() {
            @Override
            public boolean keyed() {
                return real.keyed();
            }

            @Override
            public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt) {
                jsonAttemptsOnTts.incrementAndGet();
                return real.sendJson(attempt);
            }

            @Override
            public AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice) {
                return real.sendSpeech(slot, model, text, voice);
            }
        };
        return new SlotGateway(properties, Map.of(ModelVendor.GEMINI, gemini, ModelVendor.TTS, ttsPort),
                fx.waits::add, new SlotTelemetry(new SimpleMeterRegistry(), ObservationRegistry.NOOP),
                names -> Map.of(), null, null);
    }

    @Test
    void aTtsOnlySpeechSlotIsSpeakableWithoutAGeminiKeyWhenTheBaseUrlIsSet() {
        assertThat(gateway(BASE, MODEL).canSpeak("dub-speech")).isTrue();
    }

    @Test
    void aTtsOnlySpeechSlotIsNotSpeakableWithoutTheBaseUrl() {
        SlotGateway unconfigured = gateway("", MODEL);

        assertThat(unconfigured.canSpeak("dub-speech")).isFalse();
        assertThat(unconfigured.speak("dub-speech", "Xin chào", "Trúc Ly"))
                .isEqualTo(new LlmSpeechResult.Failed(Kind.REJECTED));
    }

    @Test
    void speechGoesToTheTtsServiceWithTheModelWithoutItsPrefix() {
        tts.expect(MockRestRequestMatchers.requestTo(BASE + "/v1/audio/speech"))
                .andExpect(MockRestRequestMatchers.method(HttpMethod.POST))
                .andExpect(MockRestRequestMatchers.jsonPath("$.model").value("vieneu-v3-turbo"))
                .andExpect(MockRestRequestMatchers.jsonPath("$.voice").value("Trúc Ly"))
                .andRespond(MockRestResponseCreators.withSuccess(WAV, MediaType.parseMediaType("audio/wav")));

        LlmSpeechResult result = gateway(BASE, MODEL).speak("dub-speech", "Xin chào", "Trúc Ly");

        assertThat(result).isInstanceOfSatisfying(LlmSpeechResult.Spoken.class, spoken -> {
            assertThat(spoken.wav()).isEqualTo(WAV);
            assertThat(spoken.model()).isEqualTo(MODEL);
        });
        tts.verify();
    }

    @Test
    void aFailingTtsServiceFailsTheSlotRetryably() {
        tts.expect(MockRestRequestMatchers.requestTo(BASE + "/v1/audio/speech"))
                .andRespond(MockRestResponseCreators.withServerError());

        assertThat(gateway(BASE, MODEL).speak("dub-speech", "Xin chào", "Trúc Ly"))
                .isEqualTo(new LlmSpeechResult.Failed(Kind.UPSTREAM));
    }

    @Test
    void aJsonSlotListingOnlyTtsModelsFindsNoCandidate() {
        SlotGateway gateway = gateway(BASE, MODEL);

        LlmJsonResult result = gateway.generateJson(
                new com.flowcortex.llm.api.LlmSlotRequest("dub-speech", null, "T", null, null));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        assertThat(gateway.canServe("dub-speech")).isFalse();
        assertThat(jsonAttemptsOnTts.get()).isZero();
    }
}

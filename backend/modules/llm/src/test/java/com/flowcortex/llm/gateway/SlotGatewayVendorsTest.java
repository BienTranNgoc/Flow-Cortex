package com.flowcortex.llm.gateway;

import static com.flowcortex.llm.gateway.GatewayFixture.ARK_KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.DEEPSEEK;
import static com.flowcortex.llm.gateway.GatewayFixture.FLASH;
import static com.flowcortex.llm.gateway.GatewayFixture.KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.LITE;
import static com.flowcortex.llm.gateway.GatewayFixture.OLLAMA_BASE;
import static com.flowcortex.llm.gateway.GatewayFixture.QWEN;
import static com.flowcortex.llm.gateway.GatewayFixture.SCHEMA;
import static com.flowcortex.llm.gateway.GatewayFixture.SEED;
import static com.flowcortex.llm.gateway.GatewayFixture.TTS;
import static com.flowcortex.llm.gateway.GatewayFixture.arkAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.geminiAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.ollamaAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.slot;
import static com.flowcortex.llm.gateway.GatewayFixture.slots;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.api.LlmVideo;
import com.flowcortex.llm.gateway.GatewayFixture.StubServer;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Both vendors in one walk: the key and input filters, the fallbacks, the deadline and the abort. */
@ExtendWith(OutputCaptureExtension.class)
class SlotGatewayVendorsTest {

    private static final Duration CALL = Duration.ofSeconds(60);

    private final GatewayFixture fx = new GatewayFixture();

    private static LlmSlotRequest request(Duration deadline, LlmVideo video) {
        return new LlmSlotRequest("s", null, "translate these", SCHEMA, null, deadline, video);
    }

    private static LlmVideo video(int bytes) {
        return new LlmVideo(new byte[bytes], "video/mp4", 1.0);
    }

    private SlotGateway stubbed(String geminiKey, String arkKey, String... models) {
        return fx.stubbed(slots(Map.of("s", slot(1, CALL, false, models), "voice", slot(1, CALL, false, models))),
                geminiKey, arkKey, null, null);
    }

    private SlotGateway withOllama(String geminiKey, String arkKey, String ollamaBase, String... models) {
        return fx.stubbed(slots(Map.of("s", slot(1, CALL, false, models), "voice", slot(1, CALL, false, models))),
                geminiKey, arkKey, ollamaBase, null, null);
    }

    @Test
    void anUnkeyedGeminiAndAnUrlSetOllamaMakeTheOllamaModelTheCandidate() {
        fx.expectOllama().andExpect(jsonPath("$.model").value("qwen2.5:3b"))
                .andExpect(jsonPath("$.response_format.type").value("json_schema"))
                .andRespond(withSuccess(ollamaAnswer("[\"ok\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = withOllama("", "", OLLAMA_BASE, QWEN, FLASH).generateJson(request(null, null));

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"ok\"]", "qwen2.5:3b", 0, 0));
        fx.ollama.verify();
        fx.gemini.verify();
    }

    @Test
    void anImageCallReachesAnOllamaModelWithItsImages() {
        fx.expectOllama().andExpect(jsonPath("$.messages[0].content[1].text").value("product_1"))
                .andExpect(jsonPath("$.messages[0].content[2].image_url.url").value("data:image/jpeg;base64,AQID"))
                .andRespond(withSuccess(ollamaAnswer("[]"), MediaType.APPLICATION_JSON));
        LlmSlotRequest request = new LlmSlotRequest("s", null, "check these", SCHEMA, null, null, null,
                List.of(new LlmImage("product_1", "image/jpeg", new byte[]{1, 2, 3})));

        LlmJsonResult result = withOllama("", "", OLLAMA_BASE, QWEN).generateJson(request);

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        fx.ollama.verify();
    }

    @Test
    void anImageCallLeavesArkModelsOut(CapturedOutput output) {
        LlmSlotRequest request = new LlmSlotRequest("s", null, "check these", SCHEMA, null, null, null,
                List.of(new LlmImage("product_1", "image/jpeg", new byte[]{1, 2, 3})));

        LlmJsonResult result = stubbed("", ARK_KEY, SEED).generateJson(request);

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        assertThat(output.getAll()).contains("outcome=input_unsupported");
        fx.ark.verify();
    }

    @Test
    void anOllamaModelWithABlankBaseUrlIsSkippedAndGeminiAnswers() {
        fx.expectGemini(FLASH).andRespond(withSuccess(geminiAnswer("[\"ok\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = withOllama(KEY, "", "  ", QWEN, FLASH).generateJson(request(null, null));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        fx.ollama.verify();
        fx.gemini.verify();
    }

    @Test
    void anOllamaChainWithNoBaseUrlAndNoOtherVendorFailsRejectedWithoutARequest() {
        LlmJsonResult result = withOllama("", "", "", QWEN).generateJson(request(null, null));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        fx.ollama.verify();
    }

    @Test
    void ollamaDownFallsThroughToGemini() {
        fx.expectOllama().andRespond(
                org.springframework.test.web.client.response.MockRestResponseCreators
                        .withException(new java.net.ConnectException("refused")));
        fx.expectGemini(FLASH).andRespond(withSuccess(geminiAnswer("[\"ok\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = withOllama(KEY, "", OLLAMA_BASE, QWEN, FLASH).generateJson(request(null, null));

        assertThat(result).isInstanceOfSatisfying(LlmJsonResult.Answered.class,
                answered -> assertThat(answered.model()).isEqualTo(FLASH));
        fx.ollama.verify();
        fx.gemini.verify();
    }

    @Test
    void aSpeechCallNeverPicksAnOllamaModel() {
        fx.gemini.expect(org.springframework.test.web.client.match.MockRestRequestMatchers
                .requestTo(GatewayFixture.GEMINI_BASE + "/interactions"))
                .andExpect(jsonPath("$.model").value(TTS))
                .andRespond(withSuccess("{\"steps\":[{\"content\":[{\"type\":\"audio\",\"data\":\"UklGRg==\"}]}]}",
                        MediaType.APPLICATION_JSON));

        LlmSpeechResult result = withOllama(KEY, "", OLLAMA_BASE, QWEN, TTS).speak("voice", "Xin chào", "Kore");

        assertThat(result).isInstanceOf(LlmSpeechResult.Spoken.class);
        fx.ollama.verify();
        fx.gemini.verify();
    }

    @Test
    void aSpeechCallWithOnlyOllamaModelsFailsRejectedWithoutARequest() {
        LlmSpeechResult result = withOllama("", "", OLLAMA_BASE, QWEN).speak("voice", "Xin chào", "Kore");

        assertThat(result).isEqualTo(new LlmSpeechResult.Failed(Kind.REJECTED));
        fx.ollama.verify();
    }

    @Test
    void anArkOnlyKeyDoesNotServeAGeminiOnlySlot() {
        assertThat(withOllama("", ARK_KEY, "", FLASH).canServe("s")).isFalse();
        assertThat(withOllama("", "", "", FLASH).canServe("s")).isFalse();
        assertThat(withOllama(KEY, "", "", FLASH).canServe("s")).isTrue();
    }

    @Test
    void anOllamaBaseUrlServesASlotOnlyWhenItListsAnOllamaModel() {
        assertThat(withOllama("", "", OLLAMA_BASE, QWEN).canServe("s")).isTrue();
        assertThat(withOllama("", "", OLLAMA_BASE, FLASH).canServe("s")).isFalse();
        assertThat(withOllama("", "", " ", QWEN).canServe("s")).isFalse();
    }

    @Test
    void onlyAGeminiKeyServesSpeech() {
        assertThat(withOllama(KEY, "", "", TTS).canSpeak("voice")).isTrue();
        assertThat(withOllama("", "", OLLAMA_BASE, QWEN, TTS).canSpeak("voice")).isFalse();
        assertThat(withOllama("", ARK_KEY, "", SEED, TTS).canSpeak("voice")).isFalse();
        assertThat(withOllama(KEY, "", "", QWEN).canSpeak("voice")).isFalse();
    }

    @Test
    void geminiFallsBackToArk() {
        fx.expectGemini(FLASH).andRespond(withServerError());
        fx.expectArk().andExpect(jsonPath("$.model").value(SEED))
                .andRespond(withSuccess(arkAnswer("[\"ok\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = stubbed(KEY, ARK_KEY, FLASH, SEED).generateJson(request(null, null));

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"ok\"]", SEED, 0, 0));
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void arkFallsBackToGeminiOnARejection() {
        fx.expectArk().andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":{\"code\":\"InvalidParameter\"}}"));
        fx.expectGemini(FLASH).andRespond(withSuccess(geminiAnswer("[\"ok\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = stubbed(KEY, ARK_KEY, SEED, FLASH).generateJson(request(null, null));

        assertThat(result).isInstanceOfSatisfying(LlmJsonResult.Answered.class,
                answered -> assertThat(answered.model()).isEqualTo(FLASH));
        assertThat(fx.waits).isEmpty();
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void anUnkeyedArkModelIsLeftOut() {
        fx.expectGemini(FLASH).andRespond(withServerError());

        LlmJsonResult result = stubbed(KEY, " ", FLASH, SEED).generateJson(request(null, null));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.UPSTREAM));
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void onlyUnkeyedModelsFailRejectedWithoutARequest(CapturedOutput output) {
        LlmJsonResult result = stubbed(KEY, "", SEED, DEEPSEEK).generateJson(request(null, null));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        assertThat(output.getAll().split("outcome=config_error", -1)).hasSize(2);
        assertThat(output.getAll()).contains("reason=missing_api_key").doesNotContain(ARK_KEY);
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void noGeminiKeyButArkKeyedServesArk() {
        fx.expectArk().andRespond(withSuccess(arkAnswer("[]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = stubbed("", ARK_KEY, FLASH, SEED).generateJson(request(null, null));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void aSpeechCallLeavesArkModelsOut() {
        fx.gemini.expect(org.springframework.test.web.client.match.MockRestRequestMatchers
                .requestTo(GatewayFixture.GEMINI_BASE + "/interactions"))
                .andExpect(jsonPath("$.model").value(TTS))
                .andRespond(withSuccess("{\"steps\":[{\"content\":[{\"type\":\"audio\",\"data\":\"UklGRg==\"}]}]}",
                        MediaType.APPLICATION_JSON));

        LlmSpeechResult result = stubbed(KEY, ARK_KEY, SEED, TTS).speak("voice", "Xin chào", "Kore");

        assertThat(result).isInstanceOf(LlmSpeechResult.Spoken.class);
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void tooLittleTimeForTheFallbackEndsTimeout() {
        fx.expectGemini(FLASH).andRespond(request -> {
            sleep(900);
            return withServerError().createResponse(request);
        });

        LlmJsonResult result = stubbed(KEY, ARK_KEY, FLASH, SEED)
                .generateJson(request(Duration.ofSeconds(2), null));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        fx.ark.verify();
    }

    @Test
    void anAttemptIsCutToTheTimeLeft() throws IOException {
        try (StubServer stalling = new StubServer()) {
            SlotGateway gateway = fx.overHttp(slots(Map.of("s", slot(1, CALL, false, FLASH))), stalling.base(),
                    Duration.ofSeconds(30), null, null);
            long started = System.nanoTime();

            LlmJsonResult result = gateway.generateJson(request(Duration.ofMillis(1_500), null));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

            assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
            assertThat(elapsed).isBetween(Duration.ofMillis(1_100), Duration.ofMillis(1_450));
        }
    }

    @Test
    void aCutAttemptEndsTimeoutNotInterrupted(CapturedOutput output) throws IOException {
        try (StubServer stalling = new StubServer()) {
            SlotGateway gateway = fx.overHttp(slots(Map.of("s", slot(1, CALL, false, FLASH))), stalling.base(),
                    Duration.ofSeconds(30), null, null);

            LlmJsonResult result = gateway.generateJson(request(Duration.ofMillis(1_500), null));

            assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
            assertThat(Thread.currentThread().isInterrupted()).isFalse();
            assertThat(fx.meters.get("llm.requests").tag("model", FLASH).tag("outcome", "timeout").timer().count())
                    .isEqualTo(1);
            assertThat(output.getAll()).contains("outcome=timeout").contains("reason=deadline");
        }
    }

    @Test
    void aWaitLongerThanTheTimeLeftIsNotTaken() {
        fx.expectGemini(FLASH).andRespond(withServerError());
        SlotGateway gateway = fx.stubbed(slots(Map.of("s", slot(3, CALL, false, FLASH))), KEY, ARK_KEY, null, null);

        LlmJsonResult result = gateway.generateJson(request(Duration.ofSeconds(5), null));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        assertThat(fx.waits).isEmpty();
        fx.gemini.verify();
    }

    @Test
    void anInterruptDuringAnAttemptSendsNothingMore() throws Exception {
        try (StubServer stalling = new StubServer()) {
            SlotGateway gateway = fx.overHttp(slots(Map.of("s", slot(1, CALL, false, FLASH, SEED))),
                    stalling.base(), Duration.ofSeconds(30), null, null);
            Thread caller = Thread.currentThread();
            Thread interrupter = new Thread(() -> {
                sleep(400);
                caller.interrupt();
            });
            interrupter.start();
            try {
                assertThatThrownBy(() -> gateway.generateJson(request(Duration.ofSeconds(20), null)))
                        .isInstanceOf(IllegalStateException.class);
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
            assertThat(stalling.requests.get()).isEqualTo(1);
        }
    }

    @Test
    void aVideoCallLeavesGeminiOut(CapturedOutput output) {
        fx.expectArk().andExpect(jsonPath("$.messages[0].content[1].type").value("video_url"))
                .andRespond(withSuccess(arkAnswer("[]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = stubbed(KEY, ARK_KEY, FLASH, SEED).generateJson(request(null, video(10)));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        assertThat(output.getAll()).contains("outcome=input_unsupported").contains("model=" + FLASH);
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void aGeminiOnlyChainWithAVideoFailsRejected(CapturedOutput output) {
        LlmJsonResult result = stubbed(KEY, ARK_KEY, FLASH, LITE).generateJson(request(null, video(10)));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        assertThat(output.getAll()).contains("outcome=input_unsupported");
        fx.gemini.verify();
        fx.ark.verify();
    }

    @Test
    void aCallWithoutADeadlineRunsTheAttemptOnTheCallingThread() {
        AtomicInteger sent = new AtomicInteger();
        Thread caller = Thread.currentThread();
        fx.expectGemini(FLASH).andRespond(request -> {
            sent.incrementAndGet();
            assertThat(Thread.currentThread()).isSameAs(caller);
            return withSuccess(geminiAnswer("[]"), MediaType.APPLICATION_JSON).createResponse(request);
        });

        stubbed(KEY, ARK_KEY, FLASH).generateJson(request(null, null));

        assertThat(sent.get()).isEqualTo(1);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}

package com.flowcortex.llm.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gemini.GeminiModelPort;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.common.KeyValue;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

/** The model chains over HTTP: requests, waits, fallbacks, interrupts and what is logged. */
@ExtendWith(OutputCaptureExtension.class)
class SlotGatewayTest {

    private static final String KEY = "fake-key-3c9e";
    private static final String BASE = "https://gemini.test/v1beta";
    private static final String LITE = "gemini-3.5-flash-lite";
    private static final String FLASH = "gemini-3.8-flash";
    private static final String TTS = "gemini-3.8-flash-tts";
    private static final String LITE_TTS = "gemini-3.8-flash-lite-tts";
    private static final String TRANSLATE = "dub-translate";
    private static final String SPEECH = "dub-speech";
    private static final String ASSISTANT = "support-assistant";
    private static final Function<Collection<String>, Map<String, Boolean>> NO_ENTRIES = models -> Map.of();
    private static final String SCHEMA = "{\"type\":\"ARRAY\",\"items\":{\"type\":\"STRING\"}}";
    private static final String TEXT = "Xin chào <long pause> Tạm biệt";
    private static final String QUOTA_BODY = "{\"error\":{\"code\":429,\"message\":\"Rate limit exceeded for model "
            + "(limit: 10 requests per day on Free Tier). Please retry in 16h57m32s\",\"status\":\"RESOURCE_EXHAUSTED\"}}";
    private static final List<Duration> WAITS = List.of(Duration.ofSeconds(10), Duration.ofSeconds(30));

    private final List<Duration> waits = new ArrayList<>();
    private final List<Observation.Context> attempts = new CopyOnWriteArrayList<>();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private static GeminiProperties properties(String key, String base) {
        return new GeminiProperties(key, URI.create(base), Duration.ofSeconds(5), Duration.ofSeconds(20),
                Duration.ofSeconds(20));
    }

    private static GeminiSlotProperties slots(List<Duration> retryWaits, Duration callTimeout) {
        int attempts = retryWaits.size() + 1;
        return new GeminiSlotProperties(Map.of(
                TRANSLATE, new Slot(List.of(LITE, FLASH), attempts, retryWaits, callTimeout, null, null),
                SPEECH, new Slot(List.of(TTS, LITE_TTS), attempts, retryWaits, callTimeout, null, null),
                ASSISTANT, new Slot(List.of(LITE, FLASH), 1, List.of(), callTimeout, "off", "BLOCK_ONLY_HIGH")),
                null);
    }

    private ObservationRegistry recording() {
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }

            @Override
            public void onStop(Observation.Context context) {
                attempts.add(context);
            }
        });
        return registry;
    }

    private static SlotGateway gateway(GeminiProperties properties, GeminiSlotProperties slots,
            Function<Duration, RestClient> clientFor, SlotGateway.Sleeper sleeper, SlotTelemetry telemetry,
            Function<Collection<String>, Map<String, Boolean>> activity) {
        return new SlotGateway(slots, new GeminiModelPort(properties, slots, clientFor), sleeper, telemetry, activity);
    }

    private static RestClient realClient(Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().build());
        requests.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(requests).build();
    }

    private SlotGateway client(List<Duration> retryWaits) {
        return gateway(properties(KEY, BASE), slots(retryWaits, Duration.ofSeconds(60)),
                timeout -> builder.build(), waits::add, new SlotTelemetry(meters, recording()), NO_ENTRIES);
    }

    private SlotGateway client() {
        return client(WAITS);
    }

    private SlotGateway client(Map<String, Boolean> registry) {
        return client(models -> registry);
    }

    private SlotGateway client(Function<Collection<String>, Map<String, Boolean>> activity) {
        return gateway(properties(KEY, BASE), slots(WAITS, Duration.ofSeconds(60)),
                timeout -> builder.build(), waits::add, new SlotTelemetry(meters, recording()), activity);
    }

    private SlotGateway overRealHttp(String base, Duration callTimeout) {
        return gateway(properties(KEY, base), slots(WAITS, callTimeout), SlotGatewayTest::realClient, waits::add,
                new SlotTelemetry(meters, recording()), NO_ENTRIES);
    }

    /** Each attempt the client made, in order, as {@code model#attempt:outcome}. */
    private List<String> attemptOutcomes() {
        return attempts.stream()
                .map(call -> keyValues(call).get("model") + "#" + keyValues(call).get("attempt") + ":"
                        + keyValues(call).get("outcome"))
                .toList();
    }

    private ResponseActions expectTranslate(String model) {
        return server.expect(requestTo(BASE + "/models/" + model + ":generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", KEY))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value("translate these"))
                .andExpect(jsonPath("$.generationConfig.responseMimeType").value("application/json"))
                .andExpect(jsonPath("$.generationConfig.responseSchema.type").value("ARRAY"))
                .andExpect(jsonPath("$.generationConfig.temperature").doesNotExist());
    }

    private ResponseActions expectAssistant(String model) {
        return server.expect(requestTo(BASE + "/models/" + model + ":generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.systemInstruction.parts[0].text").value("answer from the articles"))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value("how do I reset my password"))
                .andExpect(jsonPath("$.generationConfig.temperature").value(0.2))
                .andExpect(jsonPath("$.generationConfig.maxOutputTokens").value(65536))
                .andExpect(jsonPath("$.safetySettings.length()").value(4))
                .andExpect(jsonPath("$.safetySettings[0].category").value("HARM_CATEGORY_HARASSMENT"))
                .andExpect(jsonPath("$.safetySettings[0].threshold").value("BLOCK_ONLY_HIGH"))
                .andExpect(jsonPath("$.safetySettings[1].category").value("HARM_CATEGORY_HATE_SPEECH"))
                .andExpect(jsonPath("$.safetySettings[1].threshold").value("BLOCK_ONLY_HIGH"))
                .andExpect(jsonPath("$.safetySettings[2].category").value("HARM_CATEGORY_SEXUALLY_EXPLICIT"))
                .andExpect(jsonPath("$.safetySettings[2].threshold").value("BLOCK_ONLY_HIGH"))
                .andExpect(jsonPath("$.safetySettings[3].category").value("HARM_CATEGORY_DANGEROUS_CONTENT"))
                .andExpect(jsonPath("$.safetySettings[3].threshold").value("BLOCK_ONLY_HIGH"));
    }

    @Test
    void sendsLabelledInlineImagesBesideTheSystemInstruction() {
        server.expect(requestTo(BASE + "/models/" + LITE + ":generateContent"))
                .andExpect(jsonPath("$.systemInstruction.parts[0].text").value("review images"))
                .andExpect(jsonPath("$.contents[0].parts[1].text").value("product_1"))
                .andExpect(jsonPath("$.contents[0].parts[2].inlineData.mimeType").value("image/jpeg"))
                .andExpect(jsonPath("$.contents[0].parts[2].inlineData.data").value("AQID"))
                .andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));

        var request = new LlmSlotRequest(ASSISTANT, "review images", "product", SCHEMA,
                null, null, null, List.of(new LlmImage("product_1", "image/jpeg", new byte[]{1, 2, 3})));
        assertThat(client().generateJson(request)).isInstanceOf(LlmJsonResult.Answered.class);
        server.verify();
    }

    private static LlmSlotRequest assistantQuestion() {
        return new LlmSlotRequest(ASSISTANT, "answer from the articles", "how do I reset my password", SCHEMA, 0.2);
    }

    private ResponseActions expectSpeech(String model) {
        return server.expect(requestTo(BASE + "/interactions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", KEY))
                .andExpect(jsonPath("$.model").value(model))
                .andExpect(jsonPath("$.input").value(TEXT))
                .andExpect(jsonPath("$.generation_config.speech_config[0].voice").value("Kore"));
    }

    private static String candidate(String text) {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + quoted(text) + "}]},\"finishReason\":\"STOP\"}]}";
    }

    private static String quoted(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String speech(byte[] wav) {
        return "{\"steps\":[{\"type\":\"thought\"},{\"content\":[{\"type\":\"audio\",\"data\":\""
                + Base64.getEncoder().encodeToString(wav) + "\"}]}]}";
    }

    private static ResponseActions quota(ResponseActions expectation) {
        expectation.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).contentType(MediaType.APPLICATION_JSON)
                .body(QUOTA_BODY));
        return expectation;
    }

    private static Map<String, String> keyValues(Observation.Context context) {
        return context.getAllKeyValues().stream().collect(Collectors.toMap(KeyValue::getKey, KeyValue::getValue));
    }

    @Test
    void translateSendsThePromptWithTheSchemaAndNoSamplingSettingsAndReturnsTheAnswer() {
        expectTranslate(LITE)
                .andExpect(jsonPath("$.systemInstruction").doesNotExist())
                .andExpect(jsonPath("$.generationConfig.maxOutputTokens").value(65536))
                .andExpect(jsonPath("$.generationConfig.thinkingConfig").doesNotExist())
                .andExpect(jsonPath("$.safetySettings.length()").value(4))
                .andExpect(jsonPath("$.safetySettings[0].threshold").value("BLOCK_MEDIUM_AND_ABOVE"))
                .andRespond(withSuccess(candidate("[\"Xin chào\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = client().generateJson(TRANSLATE, "translate these", SCHEMA);

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"Xin chào\"]", LITE, 0, 0));
        assertThat(waits).isEmpty();
        server.verify();
    }

    @Test
    void anInactiveModelGetsNoRequestAndIsCounted() {
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));
        SlotGateway client = client(Map.of(LITE, false));

        assertThat(client.generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Answered("[]", FLASH, 0, 0));
        client.generateJson(TRANSLATE, "translate these", SCHEMA);

        assertThat(meters.get("llm.slot.skipped").tag("slot", TRANSLATE).tag("model", LITE).counter().count())
                .isEqualTo(2);
        server.verify();
    }

    @Test
    void everyModelInactiveSendsOneModelOnlyAndWarnsOnce(CapturedOutput output) {
        expectTranslate(LITE).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));

        assertThat(client(Map.of(LITE, false, FLASH, false)).generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Answered("[]", LITE, 0, 0));

        assertThat(output.getAll()).containsOnlyOnce("llm.slot.degraded").contains("slot=" + TRANSLATE)
                .contains("reason=all_inactive").doesNotContain("translate these");
        assertThat(meters.find("llm.slot.skipped").counter()).isNull();
        server.verify();
    }

    @Test
    void aRegistryFailureWalksTheConfiguredChainAndWarns(CapturedOutput output) {
        expectTranslate(LITE).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));
        SlotGateway client = client(models -> {
            throw new IllegalStateException("database down");
        });

        assertThat(client.generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Answered("[]", FLASH, 0, 0));

        assertThat(output.getAll()).containsOnlyOnce("llm.slot.degraded").contains("slot=" + TRANSLATE)
                .contains("reason=registry_unreadable").doesNotContain("database down");
        server.verify();
    }

    @Test
    void speechWithItsMainVoiceModelInactiveGivesTheNextModelEveryAttempt() {
        byte[] wav = "RIFF".getBytes(StandardCharsets.US_ASCII);
        expectSpeech(LITE_TTS).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        expectSpeech(LITE_TTS).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        expectSpeech(LITE_TTS).andRespond(withSuccess(speech(wav), MediaType.APPLICATION_JSON));

        LlmSpeechResult result = client(Map.of(TTS, false)).speak(SPEECH, TEXT, "Kore");

        assertThat(result).isInstanceOfSatisfying(LlmSpeechResult.Spoken.class, spoken -> {
            assertThat(spoken.wav()).isEqualTo(wav);
            assertThat(spoken.model()).isEqualTo(LITE_TTS);
        });
        assertThat(waits).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(30));
        server.verify();
    }

    @Test
    void theJsonBodyCarriesTheSafeguards() {
        expectAssistant(LITE).andExpect(jsonPath("$.generationConfig.thinkingConfig.thinkingLevel").value("MINIMAL"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));
        expectAssistant(FLASH).andExpect(jsonPath("$.generationConfig.thinkingConfig.thinkingLevel").value("LOW"))
                .andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(assistantQuestion()))
                .isEqualTo(new LlmJsonResult.Answered("[]", FLASH, 0, 0));
        server.verify();
    }

    @Test
    void aSchemaGeminiRefusesThrowsBeforeAnyRequest() {
        String schema = "{\"type\":\"OBJECT\",\"properties\":{\"duration_sec\":{\"type\":\"INTEGER\","
                + "\"enum\":[1,2]}}}";

        assertThatIllegalArgumentException()
                .isThrownBy(() -> client().generateJson(TRANSLATE, "translate these", schema))
                .withMessageContaining("duration_sec");

        assertThat(meters.find("llm.requests").timer()).isNull();
        server.verify();
    }

    @Test
    void anAnswerWithoutAFinishReasonIsStillTheAnswer() {
        expectTranslate(LITE).andRespond(withSuccess(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"[\\\"Xin chào\\\"]\"}]}}]}",
                MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Answered("[\"Xin chào\"]", LITE, 0, 0));
        server.verify();
    }

    @Test
    void serverErrorsMoveTheRequestToTheFallbackModelAfterTheConfiguredWaits() {
        expectTranslate(LITE).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        expectTranslate(LITE).andRespond(withException(new SocketTimeoutException("timed out")));
        expectTranslate(LITE).andRespond(withServerError());
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[\"Xin chào\"]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = client().generateJson(TRANSLATE, "translate these", SCHEMA);

        assertThat(result).isEqualTo(new LlmJsonResult.Answered("[\"Xin chào\"]", FLASH, 0, 0));
        assertThat(waits).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(30));
        server.verify();
    }

    @Test
    void theRetryWaitsAreTheConfiguredOnes() {
        for (int i = 0; i < 3; i++) {
            expectTranslate(LITE).andRespond(withServerError());
        }
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));

        client(List.of(Duration.ofSeconds(7), Duration.ofSeconds(11))).generateJson(TRANSLATE, "translate these",
                SCHEMA);

        assertThat(waits).containsExactly(Duration.ofSeconds(7), Duration.ofSeconds(11));
    }

    @Test
    void quotaOnTheMainModelOutranksAnOutageOnTheFallbackModel() {
        for (int i = 0; i < 3; i++) {
            quota(expectTranslate(LITE));
        }
        for (int i = 0; i < 3; i++) {
            expectTranslate(FLASH).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        }

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Failed(Kind.QUOTA_EXCEEDED));
        server.verify();
    }

    @Test
    void quotaRefusalsAreRetriedWithTheWaitsThenTheFallbackModelAnswers() {
        for (int i = 0; i < 3; i++) {
            quota(expectTranslate(LITE));
        }
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isInstanceOf(LlmJsonResult.Answered.class);
        assertThat(waits).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(30));
        server.verify();
    }

    @Test
    void aRejectedRequestIsNotRetriedAndGoesToTheFallbackModelAtOnce() {
        expectTranslate(LITE).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        expectTranslate(FLASH).andRespond(withSuccess(candidate("[]"), MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isInstanceOf(LlmJsonResult.Answered.class);
        assertThat(waits).isEmpty();
        server.verify();
    }

    @Test
    void anAnswerThatIsNotJsonEndsTheCallAfterOneRequest() {
        expectTranslate(LITE).andRespond(withSuccess(candidate("not json at all"), MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        server.verify();
    }

    @Test
    void aBodyThatIsNotJsonEndsTheCallAfterOneRequest() {
        expectTranslate(LITE).andRespond(withSuccess("<html>gateway page</html>", MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UNUSABLE));
        assertThat(waits).isEmpty();
        server.verify();
    }

    @Test
    void aSafetyBlockEndsTheCallAfterOneRequest() {
        expectTranslate(LITE).andRespond(withSuccess("{\"candidates\":[{\"finishReason\":\"SAFETY\"}]}",
                MediaType.APPLICATION_JSON));

        assertThat(client().generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Blocked("SAFETY"));
        server.verify();
    }

    @Test
    void speechReturnsTheDecodedWavAndTheModelThatVoicedIt() {
        byte[] wav = "RIFF....WAVE".getBytes(StandardCharsets.US_ASCII);
        expectSpeech(TTS).andRespond(withSuccess(speech(wav), MediaType.APPLICATION_JSON));

        LlmSpeechResult result = client().speak(SPEECH, TEXT, "Kore");

        assertThat(result).isInstanceOfSatisfying(LlmSpeechResult.Spoken.class, spoken -> {
            assertThat(spoken.wav()).isEqualTo(wav);
            assertThat(spoken.model()).isEqualTo(TTS);
        });
        server.verify();
    }

    @Test
    void quotaOnTheMainVoiceModelSendsTheSameRequestOnceToTheLiteModelWithoutWaiting() {
        byte[] wav = "RIFF".getBytes(StandardCharsets.US_ASCII);
        quota(expectSpeech(TTS));
        expectSpeech(LITE_TTS).andRespond(withSuccess(speech(wav), MediaType.APPLICATION_JSON));

        LlmSpeechResult result = client().speak(SPEECH, TEXT, "Kore");

        assertThat(result).isInstanceOfSatisfying(LlmSpeechResult.Spoken.class,
                spoken -> assertThat(spoken.model()).isEqualTo(LITE_TTS));
        assertThat(waits).isEmpty();
        server.verify();
    }

    @Test
    void aVoiceModelThatStaysDownHandsTheRequestOnceToTheLiteModelAfterTheWaits() {
        byte[] wav = "RIFF".getBytes(StandardCharsets.US_ASCII);
        expectSpeech(TTS).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        expectSpeech(TTS).andRespond(withException(new SocketTimeoutException("timed out")));
        expectSpeech(TTS).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        expectSpeech(LITE_TTS).andRespond(withSuccess(speech(wav), MediaType.APPLICATION_JSON));

        LlmSpeechResult result = client().speak(SPEECH, TEXT, "Kore");

        assertThat(result).isInstanceOfSatisfying(LlmSpeechResult.Spoken.class,
                spoken -> assertThat(spoken.model()).isEqualTo(LITE_TTS));
        assertThat(waits).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(30));
        server.verify();
    }

    @Test
    void aLiteVoiceModelThatIsDownTooFailsWithTheLastKindAfterFourRequests() {
        for (int i = 0; i < 3; i++) {
            expectSpeech(TTS).andRespond(withServerError());
        }
        expectSpeech(LITE_TTS).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(client().speak(SPEECH, TEXT, "Kore")).isEqualTo(new LlmSpeechResult.Failed(Kind.UPSTREAM));
        server.verify();
    }

    @Test
    void aVoiceAnswerWithoutAudioFailsAtOnceWithoutAnotherRequest() {
        expectSpeech(TTS).andRespond(withSuccess("{\"steps\":[{\"type\":\"thought\"}]}", MediaType.APPLICATION_JSON));

        assertThat(client().speak(SPEECH, TEXT, "Kore")).isEqualTo(new LlmSpeechResult.Failed(Kind.UNUSABLE));
        assertThat(waits).isEmpty();
        server.verify();
    }

    @Test
    void anAnswerWithoutAudioOnTheLiteModelAfterAQuotaRefusalIsUnusableNotQuota() {
        quota(expectSpeech(TTS));
        expectSpeech(LITE_TTS).andRespond(withSuccess("{\"steps\":[]}", MediaType.APPLICATION_JSON));

        assertThat(client().speak(SPEECH, TEXT, "Kore")).isEqualTo(new LlmSpeechResult.Failed(Kind.UNUSABLE));
        server.verify();
    }

    @Test
    void aRejectionOnTheLiteModelAfterAQuotaRefusalIsQuota() {
        quota(expectSpeech(TTS));
        expectSpeech(LITE_TTS).andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThat(client().speak(SPEECH, TEXT, "Kore")).isEqualTo(new LlmSpeechResult.Failed(Kind.QUOTA_EXCEEDED));
        server.verify();
    }

    @Test
    void anInterruptedWaitEscapesWithoutAProviderResult() {
        expectSpeech(TTS).andRespond(withServerError());
        SlotGateway interrupted = gateway(properties(KEY, BASE),
                slots(WAITS, Duration.ofSeconds(60)), timeout -> builder.build(), wait -> {
                    throw new InterruptedException("shutting down");
                }, new SlotTelemetry(meters, ObservationRegistry.NOOP), NO_ENTRIES);
        try {
            assertThatThrownBy(() -> interrupted.speak(SPEECH, TEXT, "Kore")).isInstanceOf(IllegalStateException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        server.verify();
    }

    @Test
    void anInterruptedCallEscapesWithoutAProviderResultOrAnotherRequest() {
        expectSpeech(TTS).andRespond(request -> {
            Thread.currentThread().interrupt();
            throw new IOException("Request was interrupted");
        });
        try {
            assertThatThrownBy(() -> client().speak(SPEECH, TEXT, "Kore")).isInstanceOf(IllegalStateException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(waits).isEmpty();
        server.verify();
    }

    @Test
    void anInterruptedLastAttemptOnAModelWithAFallbackSendsNothingToTheFallback() {
        expectTranslate(LITE).andRespond(withServerError());
        expectTranslate(LITE).andRespond(withServerError());
        expectTranslate(LITE).andRespond(request -> {
            Thread.currentThread().interrupt();
            throw new IOException("Request was interrupted");
        });
        try {
            assertThatThrownBy(() -> client().generateJson(TRANSLATE, "translate these", SCHEMA))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        server.verify();
    }

    @Test
    void theKeyAndTheTextNeverAppearInWhatTheClientLogs(CapturedOutput output) {
        quota(expectTranslate(LITE));
        expectTranslate(LITE).andRespond(withServerError().body("{\"error\":{\"message\":\"echo translate these\"}}"));
        expectTranslate(LITE).andRespond(withSuccess(candidate("[\"Xin chào\"]"), MediaType.APPLICATION_JSON));

        client().generateJson(TRANSLATE, "translate these", SCHEMA);

        assertThat(output).contains("model=" + LITE).doesNotContain(KEY).doesNotContain("Xin chào")
                .doesNotContain("translate these").doesNotContain("Rate limit");
    }

    @Test
    void providerCallsCarryModelAttemptAndLatencyAndNoTextOrKey(CapturedOutput output) {
        expectTranslate(LITE).andRespond(withServerError().body("{\"error\":{\"message\":\"leak-in-error-body\"}}"));
        expectTranslate(LITE).andRespond(withSuccess(candidate("[\"Xin chào\"]"), MediaType.APPLICATION_JSON));
        quota(expectSpeech(TTS));
        expectSpeech(LITE_TTS).andRespond(withSuccess(speech("RIFF".getBytes(StandardCharsets.US_ASCII)),
                MediaType.APPLICATION_JSON));
        SlotGateway client = client();

        client.generateJson(TRANSLATE, "translate these", SCHEMA);
        client.speak(SPEECH, TEXT, "Kore");

        assertThat(output).doesNotContain(KEY).doesNotContain("leak-in-error-body").doesNotContain("Xin chào")
                .doesNotContain(TEXT)
                .contains("outcome=upstream status=500 model=" + LITE + " slot=" + TRANSLATE + " attempt=1")
                .contains("outcome=answered status=200 model=" + LITE + " slot=" + TRANSLATE + " attempt=2")
                .contains("outcome=quota_exceeded status=429 model=" + TTS + " slot=" + SPEECH + " attempt=1")
                .contains("outcome=answered status=200 model=" + LITE_TTS + " slot=" + SPEECH + " attempt=1")
                .contains("latency_ms=");
        assertThat(attempts).hasSize(4);
        assertThat(attempts).allSatisfy(call -> {
            assertThat(call.getName()).isEqualTo("llm.attempt");
            assertThat(keyValues(call)).containsKeys("slot", "model", "attempt", "outcome");
            assertThat(keyValues(call).values()).noneMatch(value -> value.contains(KEY) || value.contains("Xin chào"));
        });
        assertThat(keyValues(attempts.get(3))).containsEntry("slot", SPEECH).containsEntry("model", LITE_TTS)
                .containsEntry("attempt", "1").containsEntry("outcome", "answered");
        io.micrometer.core.instrument.Timer timer = meters.get("llm.requests").tag("model", LITE)
                .tag("outcome", "upstream").timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.getId().getTags().stream().map(tag -> tag.getKey()).collect(Collectors.toSet()))
                .isEqualTo(Set.of("model", "outcome"));
    }

    @Test
    void aBlankKeyFailsRejectedWithoutCallingGemini() {
        SlotGateway unconfigured = gateway(properties(" ", BASE),
                slots(WAITS, Duration.ofSeconds(60)), timeout -> builder.build(), waits::add,
                new SlotTelemetry(meters, ObservationRegistry.NOOP), NO_ENTRIES);

        assertThat(unconfigured.canServe(TRANSLATE)).isFalse();
        assertThat(unconfigured.canSpeak(SPEECH)).isFalse();
        assertThat(unconfigured.generateJson(TRANSLATE, "translate these", SCHEMA))
                .isEqualTo(new LlmJsonResult.Failed(Kind.REJECTED));
        assertThat(unconfigured.speak(SPEECH, TEXT, "Kore")).isEqualTo(new LlmSpeechResult.Failed(Kind.REJECTED));
        server.verify();
    }

    @Test
    void anUnknownSlotIsAnIllegalArgumentAndTheWorstCasesComeFromTheSlot() {
        SlotGateway client = client();

        assertThat(client.canServe(TRANSLATE)).isTrue();
        assertThat(client.canSpeak(SPEECH)).isTrue();
        assertThat(client.jsonWorstCase(TRANSLATE)).isEqualTo(Duration.ofSeconds(440));
        assertThat(client.speechWorstCase(SPEECH)).isEqualTo(Duration.ofSeconds(280));
        assertThatIllegalArgumentException().isThrownBy(() -> client.generateJson("nope", "x", SCHEMA))
                .withMessageContaining("nope");
        assertThatIllegalArgumentException().isThrownBy(() -> client.speak("nope", "x", "Kore"));
        assertThatIllegalArgumentException().isThrownBy(() -> client.jsonWorstCase("nope"));
    }

    @Test
    void aCallThatOutlastsTheConfiguredTimeoutIsGivenUpAndRetried() throws IOException {
        AtomicInteger requests = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slow.setExecutor(Executors.newCachedThreadPool());
        slow.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                release.await(10, TimeUnit.SECONDS);
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException | IOException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        slow.start();
        try {
            SlotGateway client = overRealHttp("http://127.0.0.1:" + slow.getAddress().getPort() + "/v1beta",
                    Duration.ofMillis(200));
            long started = System.nanoTime();

            assertThat(client.generateJson(TRANSLATE, "translate these", SCHEMA))
                    .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

            assertThat(attemptOutcomes()).containsExactly(LITE + "#1:timeout", LITE + "#2:timeout",
                    LITE + "#3:timeout", FLASH + "#1:timeout", FLASH + "#2:timeout", FLASH + "#3:timeout");
            assertThat(requests.get()).isLessThanOrEqualTo(6);
            assertThat(elapsed).isLessThan(Duration.ofSeconds(6));
        } finally {
            release.countDown();
            slow.stop(0);
        }
    }

    @Test
    void anAnswerWhoseBodyStallsAfterTheHeadersIsGivenUpAndRetried() throws IOException {
        AtomicInteger requests = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        byte[] part = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"[".getBytes(StandardCharsets.UTF_8);
        HttpServer stalling = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stalling.setExecutor(Executors.newCachedThreadPool());
        stalling.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, 1_000);
                exchange.getResponseBody().write(part);
                exchange.getResponseBody().flush();
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException | IOException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        stalling.start();
        try {
            SlotGateway client = overRealHttp("http://127.0.0.1:" + stalling.getAddress().getPort() + "/v1beta",
                    Duration.ofMillis(200));
            long started = System.nanoTime();

            assertThat(client.generateJson(TRANSLATE, "translate these", SCHEMA)).isInstanceOfSatisfying(
                    LlmJsonResult.Failed.class,
                    failed -> assertThat(failed.kind()).isIn(Kind.TIMEOUT, Kind.UPSTREAM));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

            assertThat(attemptOutcomes()).hasSize(6)
                    .allSatisfy(outcome -> assertThat(outcome).matches(".*:(timeout|upstream)"));
            assertThat(requests.get()).isLessThanOrEqualTo(6);
            assertThat(elapsed).isLessThan(Duration.ofSeconds(6));
        } finally {
            release.countDown();
            stalling.stop(0);
        }
    }
}

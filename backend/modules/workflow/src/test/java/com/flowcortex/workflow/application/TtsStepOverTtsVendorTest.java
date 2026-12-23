package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.context;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.gateway.ModelPort;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gateway.SlotGateway;
import com.flowcortex.llm.gateway.SlotTelemetry;
import com.flowcortex.llm.gemini.GeminiModelPort;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import com.flowcortex.llm.tts.TtsModelPort;
import com.flowcortex.llm.tts.TtsProperties;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.workflow.application.provider.DubProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * The dub {@code tts} step over the real slot gateway with no Gemini key: the dub-speech slot lists only
 * {@code tts/vieneu-v3-turbo}, and the voice name sent to the service is the configured one.
 */
class TtsStepOverTtsVendorTest {

    private static final String MODEL = "tts/vieneu-v3-turbo";
    private static final String BASE = "http://tts.test:8000";
    private static final byte[] WAV = "RIFF....WAVE".getBytes(StandardCharsets.US_ASCII);

    private final RestClient.Builder ttsBuilder = RestClient.builder();
    private final MockRestServiceServer ttsServer = MockRestServiceServer.bindTo(ttsBuilder).build();
    /** Any request reaching it fails the test: with no Gemini key no Gemini model may be called. */
    private final RestClient.Builder geminiBuilder = RestClient.builder();
    private final MockRestServiceServer geminiServer = MockRestServiceServer.bindTo(geminiBuilder).build();

    private LlmSlots gateway() {
        GeminiSlotProperties slots = new GeminiSlotProperties(Map.of(
                "dub-translate", new Slot(List.of("gemini-3.5-flash-lite"), 1, List.of(), Duration.ofSeconds(60),
                        null, null),
                "dub-speech", new Slot(List.of(MODEL), 1, List.of(), Duration.ofSeconds(60), null, null)), null);
        ModelPort gemini = new GeminiModelPort(new GeminiProperties("", URI.create("http://gemini.test/v1beta"),
                Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(20)), slots,
                timeout -> geminiBuilder.build());
        ModelPort tts = new TtsModelPort(new TtsProperties(BASE, Duration.ofSeconds(60), 0),
                timeout -> ttsBuilder.build());
        return new SlotGateway(slots, Map.of(ModelVendor.GEMINI, gemini, ModelVendor.TTS, tts), duration -> {
        }, new SlotTelemetry(new SimpleMeterRegistry(), ObservationRegistry.NOOP), models -> Map.of(), null, null);
    }

    private static String reviewed(String vi) {
        return "{\"segments\":[{\"index\":1,\"startMs\":500,\"endMs\":3100,\"zh\":\"中文\",\"vi\":\"" + vi
                + "\",\"edited\":false}]}";
    }

    @Test
    void aFemaleRunVoicesItsLinesThroughTheTtsServiceWithTheConfiguredNameAndNoGeminiKey() {
        MediaJobs mediaJobs = mock(MediaJobs.class);
        when(mediaJobs.putRunObject(any(), anyInt(), anyString(), anyString(), any())).thenAnswer(invocation ->
                new MediaOutput(invocation.getArgument(2), "flowcortex-uploads", "runs/r/steps/7/x",
                        invocation.getArgument(3), 1L, null));
        DubProperties dub = new DubProperties(true, 13, 1.2, Map.of("female", "Trúc Ly", "male", "Hải Đăng"),
                new DubProperties.Pool(4, 4));
        TtsStepExecutor executor = new TtsStepExecutor(gateway(), mediaJobs, dub);
        ttsServer.expect(requestTo(BASE + "/v1/audio/speech")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("vieneu-v3-turbo"))
                .andExpect(jsonPath("$.voice").value("Trúc Ly"))
                .andExpect(jsonPath("$.input").value("Xin chào"))
                .andExpect(jsonPath("$.response_format").value("wav"))
                .andRespond(withSuccess(WAV, MediaType.parseMediaType("audio/wav")));
        StepContext context = context("tts", 7, reviewed("Xin chào"), "female");

        assertThat(executor.available()).isTrue();
        String output = executor.execute(context);

        assertThat(output).isEqualTo("{\"voiced\":1,\"reworded\":[]}");
        verify(mediaJobs).putRunObject(context.runId(), 7, "voice.wav", "audio/wav", WAV);
        ttsServer.verify();
        geminiServer.verify();
    }

    @Test
    void aMaleRunSendsTheConfiguredMaleName() {
        MediaJobs mediaJobs = mock(MediaJobs.class);
        when(mediaJobs.putRunObject(any(), anyInt(), anyString(), anyString(), any())).thenAnswer(invocation ->
                new MediaOutput(invocation.getArgument(2), "flowcortex-uploads", "runs/r/steps/7/x",
                        invocation.getArgument(3), 1L, null));
        DubProperties dub = new DubProperties(true, 13, 1.2, Map.of("female", "Trúc Ly", "male", "Hải Đăng"),
                new DubProperties.Pool(4, 4));
        ttsServer.expect(requestTo(BASE + "/v1/audio/speech")).andExpect(jsonPath("$.voice").value("Hải Đăng"))
                .andRespond(withSuccess(WAV, MediaType.parseMediaType("audio/wav")));

        new TtsStepExecutor(gateway(), mediaJobs, dub).execute(context("tts", 7, reviewed("Tạm biệt"), "male"));

        ttsServer.verify();
    }
}

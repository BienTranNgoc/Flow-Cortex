package com.flowcortex.llm.gateway;

import static com.flowcortex.llm.gateway.GatewayFixture.ARK_KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.DEEPSEEK;
import static com.flowcortex.llm.gateway.GatewayFixture.KEY;
import static com.flowcortex.llm.gateway.GatewayFixture.SCHEMA;
import static com.flowcortex.llm.gateway.GatewayFixture.SEED;
import static com.flowcortex.llm.gateway.GatewayFixture.arkAnswer;
import static com.flowcortex.llm.gateway.GatewayFixture.slot;
import static com.flowcortex.llm.gateway.GatewayFixture.slots;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmVideo;
import com.flowcortex.llm.ark.ArkFileDeadline;
import com.flowcortex.llm.ark.ArkFileFailure;
import com.flowcortex.llm.ark.ArkFiles;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gateway.ModelPort.JsonAttempt;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** A video through the walk: inline up to the limit, uploaded above it, and what happens to the file. */
class SlotGatewayVideoTest {

    private static final Duration CALL = Duration.ofSeconds(60);

    private final GatewayFixture fx = new GatewayFixture();

    private final ArkFiles files = mock(ArkFiles.class);

    private SlotGateway gateway(int attempts, String... models) {
        return fx.stubbed(slots(Map.of("s", slot(attempts, CALL, false, models))), KEY, ARK_KEY, null, files);
    }

    private static LlmSlotRequest request(int videoBytes, Duration deadline) {
        return new LlmSlotRequest("s", null, "what happens", SCHEMA, null, deadline,
                new LlmVideo(new byte[videoBytes], "video/mp4", 2.0));
    }

    @Test
    void aVideoUpToFortyFiveMegabytesGoesInline() {
        // A recording port: building the 60 MB request body of a real one needs more heap than a unit test has.
        List<JsonAttempt> seen = new ArrayList<>();
        ModelPort recording = new ModelPort() {
            @Override
            public boolean keyed() {
                return true;
            }

            @Override
            public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt) {
                seen.add(attempt);
                return AttemptResult.read(new LlmJsonResult.Answered("[]", SEED, 0, 0), null, 200, "answered", "");
            }

            @Override
            public AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice) {
                throw new UnsupportedOperationException();
            }
        };
        GeminiSlotProperties slots = slots(Map.of("s", slot(1, CALL, false, SEED)));
        SlotGateway gateway = new SlotGateway(slots, Map.of(ModelVendor.ARK, recording), waits -> { },
                new SlotTelemetry(fx.meters, ObservationRegistry.NOOP), models -> Map.of(), null, files);

        LlmJsonResult result = gateway.generateJson(request(45_000_000, null));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        assertThat(seen).hasSize(1);
        assertThat(seen.getFirst().videoFileId()).isNull();
        assertThat(seen.getFirst().request().video().bytes()).hasSize(45_000_000);
        verifyNoInteractions(files);
    }

    @Test
    void anInlineVideoIsSentAsADataUriWithItsFps() {
        fx.expectArk().andExpect(jsonPath("$.messages[0].content[1].video_url.url",
                        Matchers.startsWith("data:video/mp4;base64,")))
                .andExpect(jsonPath("$.messages[0].content[1].video_url.fps").value(2.0))
                .andRespond(withSuccess(arkAnswer("[]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway(1, SEED).generateJson(request(1_000, null));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        verifyNoInteractions(files);
        fx.ark.verify();
    }

    @Test
    void aLargerVideoIsUploadedOncePerModelAndDeletedWhenTheWalkLeavesIt() {
        when(files.uploadAndWait(any(), eq("video/mp4"), eq(SEED), eq(2.0), any())).thenReturn("file-1");
        fx.expectArk().andExpect(jsonPath("$.messages[0].content[1].video_url.file_id").value("file-1"))
                .andRespond(withServerError());
        fx.expectArk().andExpect(jsonPath("$.messages[0].content[1].video_url.file_id").value("file-1"))
                .andRespond(withSuccess(arkAnswer("[]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway(2, SEED).generateJson(request(45_000_001, null));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        verify(files, times(1)).uploadAndWait(any(), anyString(), anyString(), anyDouble(), any());
        verify(files, times(1)).deleteOrRecord(eq("file-1"), any(), any());
        verify(files, never()).record(anyString(), any());
        fx.ark.verify();
    }

    @Test
    void aFailedUploadFailsTheAttemptUpstreamAndTheChainMovesOn() {
        when(files.uploadAndWait(any(), anyString(), eq(SEED), anyDouble(), any()))
                .thenThrow(ArkFileFailure.class);
        when(files.uploadAndWait(any(), anyString(), eq(DEEPSEEK), anyDouble(), any())).thenReturn("file-2");
        fx.expectArk().andExpect(jsonPath("$.model").value(DEEPSEEK))
                .andRespond(withSuccess(arkAnswer("[]"), MediaType.APPLICATION_JSON));

        LlmJsonResult result = gateway(3, SEED, DEEPSEEK).generateJson(request(45_000_001, null));

        assertThat(result).isInstanceOf(LlmJsonResult.Answered.class);
        assertThat(fx.waits).isEmpty();
        verify(files, times(1)).uploadAndWait(any(), anyString(), eq(SEED), anyDouble(), any());
        verify(files, never()).deleteOrRecord(eq("file-1"), any(), any());
        verify(files).deleteOrRecord(eq("file-2"), any(), any());
        fx.ark.verify();
    }

    @Test
    void aFailedUploadOnTheOnlyModelEndsUpstream() {
        when(files.uploadAndWait(any(), anyString(), anyString(), anyDouble(), any()))
                .thenThrow(ArkFileFailure.class);

        assertThat(gateway(3, SEED).generateJson(request(45_000_001, null)))
                .isEqualTo(new LlmJsonResult.Failed(Kind.UPSTREAM));
        fx.ark.verify();
    }

    @Test
    void anInterruptAfterUploadRecordsTheFileWithoutADelete() {
        when(files.uploadAndWait(any(), anyString(), anyString(), anyDouble(), any())).thenReturn("file-1");
        fx.expectArk().andRespond(request -> {
            Thread.currentThread().interrupt();
            throw new IOException("Request was interrupted");
        });
        try {
            assertThatThrownBy(() -> gateway(1, SEED).generateJson(request(45_000_001, null)))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Thread.interrupted();
        }

        verify(files).record(eq("file-1"), any());
        verify(files, never()).deleteOrRecord(anyString(), any(), any());
    }

    @Test
    void aDeadlineDuringThePollsEndsTimeoutAndRecordsTheFile() {
        when(files.uploadAndWait(any(), anyString(), anyString(), anyDouble(), any()))
                .thenThrow(ArkFileDeadline.class);

        assertThat(gateway(1, SEED).generateJson(request(45_000_001, Duration.ofSeconds(30))))
                .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        verify(files, never()).deleteOrRecord(anyString(), any(), any());
        fx.ark.verify();
    }

    @Test
    void aDeadlineAfterAnUploadedFileRecordsItInsteadOfWaitingOnADelete() {
        when(files.uploadAndWait(any(), anyString(), anyString(), anyDouble(), any())).thenReturn("file-1");
        fx.expectArk().andRespond(r -> {
            try {
                Thread.sleep(900);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return withServerError().createResponse(r);
        });

        LlmJsonResult result = gateway(2, SEED).generateJson(request(45_000_001, Duration.ofSeconds(2)));

        assertThat(result).isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));
        verify(files).record(eq("file-1"), any());
        verify(files, never()).deleteOrRecord(anyString(), any(), any());
    }

    @Test
    void noUploadWithUnderOneSecondLeft() {
        assertThat(gateway(1, SEED).generateJson(request(45_000_001, Duration.ofSeconds(1))))
                .isEqualTo(new LlmJsonResult.Failed(Kind.TIMEOUT));

        verifyNoInteractions(files);
        fx.ark.verify();
    }
}

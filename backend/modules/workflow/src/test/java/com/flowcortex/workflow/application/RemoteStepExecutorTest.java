package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaLimits;
import jakarta.validation.ConstraintViolationException;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class RemoteStepExecutorTest {

    private final MediaJobs mediaJobs = Mockito.mock(MediaJobs.class);
    private final RemoteStepExecutor executor =
            new RemoteStepExecutor("render_video", mediaJobs, Clock.systemUTC());

    @Test
    void combinesOutputsOnlyWhenTheStepConfigDeclaresThem() {
        assertThat(executor.inputPolicy()).isEqualTo(StepExecutor.InputPolicy.STORED);
        assertThat(executor.inputPolicy("{\"profile\":\"vertical_ad_v1\"}"))
                .isEqualTo(StepExecutor.InputPolicy.STORED);
        assertThat(executor.inputPolicy("{\"outputInputs\":[]}"))
                .isEqualTo(StepExecutor.InputPolicy.STORED_WITH_OUTPUTS);
    }

    @Test
    void theInputCeilingIsTheBoundAssetsPlusEachConfiguredOutputInput() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.limitsFor("render_video"))
                .thenReturn(new MediaLimits(Duration.ofMinutes(30), Duration.ofMinutes(10), 1_000L));
        String twoOutputs = """
                {"outputInputs":[
                  {"stepOrder":2,"outputName":"speech.wav","inputKey":"speech"},
                  {"stepOrder":3,"outputName":"music.wav","inputKey":"music"}]}""";

        executor.execute(context(inputs(12), twoOutputs));

        ArgumentCaptor<MediaJob> sent = ArgumentCaptor.forClass(MediaJob.class);
        verify(mediaJobs).enqueue(sent.capture());
        assertThat(sent.getValue().inputs()).hasSize(12);
        assertThatThrownBy(() -> executor.execute(context(inputs(13), twoOutputs)))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("between 1 and 12");
        assertThatThrownBy(() -> executor.execute(context(inputs(11), "{\"profile\":\"vertical_ad_v1\"}")))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("between 1 and 10");
    }

    @Test
    void outputInputsStayOutOfTheParams() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.limitsFor("render_video"))
                .thenReturn(new MediaLimits(Duration.ofMinutes(30), Duration.ofMinutes(10), 1_000L));
        String config = """
                {"region":"auto","outputInputs":[
                  {"stepOrder":2,"outputName":"clean.png","inputKey":"image"}]}""";

        executor.execute(context(inputs(2), config));

        ArgumentCaptor<MediaJob> sent = ArgumentCaptor.forClass(MediaJob.class);
        verify(mediaJobs).enqueue(sent.capture());
        assertThat(sent.getValue().params()).containsExactly(Map.entry("region", "auto"));
        assertThat(sent.getValue().inputs()).hasSize(2);
        assertThat(executor.inputPolicy(config)).isEqualTo(StepExecutor.InputPolicy.STORED_WITH_OUTPUTS);
    }

    @Test
    void runInputStaysOutOfTheParams() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.limitsFor("render_video"))
                .thenReturn(new MediaLimits(Duration.ofMinutes(30), Duration.ofMinutes(10), 1_000L));

        executor.execute(context(inputs(1), "{\"seconds\":3,\"runInput\":\"image_2\"}"));

        ArgumentCaptor<MediaJob> sent = ArgumentCaptor.forClass(MediaJob.class);
        verify(mediaJobs).enqueue(sent.capture());
        assertThat(sent.getValue().params()).containsExactly(Map.entry("seconds", 3));
    }

    @Test
    void otherConfigKeysAreKept() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.limitsFor("render_video"))
                .thenReturn(new MediaLimits(Duration.ofMinutes(30), Duration.ofMinutes(10), 1_000L));

        executor.execute(context(inputs(1), "{\"profile\":\"vertical_ad_v1\",\"seconds\":3}"));

        ArgumentCaptor<MediaJob> sent = ArgumentCaptor.forClass(MediaJob.class);
        verify(mediaJobs).enqueue(sent.capture());
        assertThat(sent.getValue().params())
                .containsOnly(Map.entry("profile", "vertical_ad_v1"), Map.entry("seconds", 3));
    }

    @Test
    void aDisabledMediaEngineFailsTheStepAndPublishesNoJob() {
        when(mediaJobs.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> executor.execute(context(inputs(1), null)))
                .isInstanceOfSatisfying(StepFailedException.class, e -> assertThat(e.code()).isEqualTo("media_disabled"));
        verify(mediaJobs, never()).enqueue(any());
    }

    @Test
    void aJobThatBreaksTheContractFailsTheStepAsContractViolation() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.limitsFor("render_video"))
                .thenReturn(new MediaLimits(Duration.ofMinutes(30), Duration.ofMinutes(10), 1_000L));
        Mockito.doThrow(new ConstraintViolationException("params invalid", Set.of()))
                .when(mediaJobs).enqueue(any());

        assertThatThrownBy(() -> executor.execute(context(inputs(1), null)))
                .isInstanceOfSatisfying(StepFailedException.class,
                        e -> assertThat(e.code()).isEqualTo("contract_violation"));
    }

    private static StepContext context(String input, String config) {
        return new StepContext(UUID.randomUUID(), UUID.randomUUID(), 4, "render_video", (short) 1, input, config, null);
    }

    private static String inputs(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> "{\"key\":\"image_" + i + "\",\"bucket\":\"flowcortex-media\",\"objectKey\":\"k" + i + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }
}

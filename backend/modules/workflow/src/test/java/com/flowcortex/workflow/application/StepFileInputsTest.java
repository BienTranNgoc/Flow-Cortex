package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.application.StepTypesView.FileSlot;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The slot table of {@link StepFileInputs}; the worker pytest {@code test_step_file_ports.py} pins it to the handlers. */
class StepFileInputsTest {

    private static List<FileSlot> slots(String type) {
        return StepFileInputs.declared(type).orElseThrow();
    }

    private static FileSlot slot(String type, String key) {
        return slots(type).stream().filter(candidate -> candidate.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void stillTakesOneRequiredImage() {
        assertThat(slots("still")).containsExactly(
                new FileSlot("image", false, 1, 1, true, List.of("image"), false));
    }

    @Test
    void theVideoReadersTakeOneRequiredVideo() {
        for (String type : List.of("inspect", "contact_sheet", "detect_shots", "flip", "reframe", "derive",
                "caption_burn")) {
            assertThat(slots(type)).as(type).containsExactly(
                    new FileSlot("video", false, 1, 1, true, List.of("video"), false));
        }
        assertThat(slots("clean_overlay")).containsExactly(
                new FileSlot("image", false, 1, 1, true, List.of("image"), false));
    }

    @Test
    void gradeMatchTakesOneToTwoShotsButOnlyTheFirstIsRequired() {
        assertThat(slots("grade_match")).containsExactly(
                new FileSlot("shot", true, 1, 2, true, List.of("video"), false));
    }

    @Test
    void concatVideoTakesTwoToTwentyOneClipsAndAnOptionalNarration() {
        assertThat(slots("concat_video")).containsExactly(
                new FileSlot("clip", true, 2, 21, true, List.of("video"), false),
                new FileSlot("narration", false, 0, 1, false, List.of("audio"), false));
    }

    @Test
    void timelineAudioTakesOneToTwoHundredNumberedVoiceClips() {
        assertThat(slots("timeline_audio")).containsExactly(
                new FileSlot("clip", true, 1, 200, true, List.of("audio"), false));
        assertThat(StepFileOutputs.declared("timeline_audio")).contains(java.util.Set.of("timeline.mp3"));
    }

    @Test
    void hearSpeechTakesOneSoundAndRecordsNoFile() {
        assertThat(slots("hear_speech")).containsExactly(
                new FileSlot("audio", false, 1, 1, true, List.of("audio"), false));
        assertThat(StepFileOutputs.declared("hear_speech")).contains(java.util.Set.of());
    }

    @Test
    void clipFramesTakesOneVideoAndRecordsOnePicture() {
        assertThat(slots("clip_frames")).containsExactly(
                new FileSlot("video", false, 1, 1, true, List.of("video"), false));
        assertThat(StepFileOutputs.declared("clip_frames")).contains(java.util.Set.of("frames.jpg"));
    }

    @Test
    void probeAndExtractAudioTakeTheRunUploadAsAnOptionalMedia() {
        for (String type : List.of("probe", "extract_audio")) {
            assertThat(slots(type)).as(type).containsExactly(
                    new FileSlot("media", false, 0, 1, false, List.of("video", "audio"), true));
        }
    }

    @Test
    void separateAudioPublishesAudioNotMediaSoAReferenceNeverCollidesWithTheUpload() {
        assertThat(slots("separate_audio")).containsExactly(
                new FileSlot("audio", false, 0, 1, false, List.of("audio", "video"), true));
    }

    @Test
    void alignAudioTakesOneRequiredSpeech() {
        assertThat(slots("align_audio")).containsExactly(
                new FileSlot("speech", false, 1, 1, true, List.of("audio"), false));
    }

    @Test
    void composeDubTakesAVoiceAndAnOptionalPictureBackgroundAndEffects() {
        assertThat(slots("compose_dub")).containsExactly(
                new FileSlot("voice", false, 1, 1, true, List.of("audio"), false),
                new FileSlot("video", false, 0, 1, false, List.of("video"), true),
                new FileSlot("background", false, 0, 1, false, List.of("audio"), false),
                new FileSlot("effects", false, 0, 1, false, List.of("audio"), false));
    }

    @Test
    void theSalesDubStepsTakeTheRunsOwnVideoAndTheFilesOfEarlierSteps() {
        assertThat(slots("transcribe")).containsExactly(
                new FileSlot("media", false, 0, 1, false, List.of("video"), true),
                new FileSlot("audio", false, 1, 1, true, List.of("audio"), false));
        assertThat(slots("compose_sales_dub")).containsExactly(
                new FileSlot("media", false, 0, 1, false, List.of("video"), true),
                new FileSlot("music", false, 1, 1, true, List.of("audio"), false),
                new FileSlot("manifest", false, 1, 1, true, List.of("json"), false),
                new FileSlot("voice", false, 0, 1, false, List.of("audio"), false));
    }

    @Test
    void renderVideoDeclaresEveryPortItsHandlerChecks() {
        assertThat(slots("render_video")).containsExactly(
                new FileSlot("image", true, 0, 10, false, List.of("image"), true),
                new FileSlot("speech", false, 1, 1, true, List.of("audio"), false),
                new FileSlot("generated_video", true, 1, 2, true, List.of("video"), false),
                new FileSlot("mc", false, 0, 1, false, List.of("image"), false),
                new FileSlot("background", false, 0, 1, false, List.of("image"), false));
        assertThat(slot("render_video", "generated_video").max()).isEqualTo(2);
    }

    @Test
    void typesThatReadNoFileDeclareAnEmptyList() {
        for (String type : List.of("fetch_video", "ingest_video", "ingest_image", "echo", "fail", "translate", "tts",
                "APPROVAL_CHECKPOINT", "qa.review")) {
            assertThat(StepFileInputs.declared(type)).as(type).contains(List.of());
        }
    }

    @Test
    void anUndeclaredTypeHasNoDeclaration() {
        assertThat(StepFileInputs.declared("llm.text")).isEqualTo(Optional.empty());
        assertThat(StepFileInputs.declared("image.gen")).isEqualTo(Optional.empty());
        assertThat(StepFileInputs.declared("generate_video")).isEqualTo(Optional.empty());
        assertThat(StepFileInputs.declared("something.new")).isEqualTo(Optional.empty());
    }
}

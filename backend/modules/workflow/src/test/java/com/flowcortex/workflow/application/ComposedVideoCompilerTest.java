package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideoPlan.Audio;
import com.flowcortex.workflow.api.ComposedVideoPlan.Scene;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ComposedVideoCompilerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "nano-banana-2-lite";
    private static final UUID PHOTO = UUID.fromString("0f4a7c52-9d1e-4b7a-9a53-2c6f1e8b4d10");
    private static final UUID OTHER_PHOTO = UUID.fromString("0f4a7c52-9d1e-4b7a-9a53-2c6f1e8b4d11");
    private static final String VOICE = "1 voice generate_speech {\"profile\":\"vi_voice_v1\",\"payloadFields\":"
            + "{\"script\":\"narration\",\"voiceGender\":\"voiceGender\",\"sourceRevisionId\":\"sourceRevisionId\"}}";

    @Test
    void threeScenesWithAPhotoInTheSecond() {
        List<WorkflowStep> steps = ComposedVideoCompiler.compile(plan(Audio.VOICE_FEMALE,
                new Scene("một", null, "first"), new Scene("hai", PHOTO, null), new Scene("ba", null, "third")),
                MODEL);

        assertSteps(steps,
                VOICE,
                "2 picture_1 image.gen " + picture("first"),
                "3 motion_1 still " + generated("zoom_in", 2),
                "4 motion_2 still {\"durationSec\":3.0,\"motion\":\"zoom_out\",\"runInput\":\"image_1\"}",
                "5 picture_3 image.gen " + picture("third"),
                "6 motion_3 still " + generated("zoom_in", 5),
                "7 join concat_video {\"aspectRatio\":\"9:16\",\"durationPolicy\":\"match_audio\",\"outputInputs\":["
                        + clip(3, 1) + "," + clip(4, 2) + "," + clip(6, 3) + ","
                        + "{\"stepOrder\":1,\"outputName\":\"speech.wav\",\"inputKey\":\"narration\"}]}");
        assertThat(steps).allSatisfy(step -> {
            assertThat(step.getWorkflowId()).isEqualTo(ComposedVideoWorkflow.ID);
            assertThat(step.getInputRef()).isNull();
        });
    }

    @Test
    void photosOnlyWithoutAVoiceAreMotionsAndTheJoin() {
        ComposedVideoPlan plan = plan(Audio.NONE, new Scene("", PHOTO, null), new Scene("", OTHER_PHOTO, null));

        assertSteps(ComposedVideoCompiler.compile(plan, MODEL),
                "1 motion_1 still {\"durationSec\":5.0,\"motion\":\"zoom_in\",\"runInput\":\"image_1\"}",
                "2 motion_2 still {\"durationSec\":5.0,\"motion\":\"zoom_out\",\"runInput\":\"image_2\"}",
                "3 join concat_video {\"aspectRatio\":\"9:16\",\"durationPolicy\":\"match_audio\",\"outputInputs\":["
                        + clip(1, 1) + "," + clip(2, 2) + "]}");
    }

    @Test
    void oneSceneIsAPlanToo() {
        assertThat(ComposedVideoCompiler.compile(plan(Audio.VOICE_MALE, new Scene("một", null, "only")), MODEL))
                .extracting(WorkflowStep::getType)
                .containsExactly("generate_speech", "image.gen", "still", "concat_video");
    }

    @Test
    void onePhotoInTwoScenesIsBoundOnce() {
        ComposedVideoPlan plan = plan(Audio.NONE, new Scene("", OTHER_PHOTO, null), new Scene("", PHOTO, null),
                new Scene("", OTHER_PHOTO, null));

        assertThat(ComposedVideoCompiler.uploadIds(plan)).containsExactly(OTHER_PHOTO, PHOTO);
        assertThat(ComposedVideoCompiler.compile(plan, MODEL).stream().limit(3)
                .map(step -> read(step.getConfig()).path("runInput").asText()))
                .containsExactly("image_1", "image_2", "image_1");
    }

    @Test
    void theRunInputHoldsThePlanAndWhatTheVoiceReads() {
        UUID revision = UUID.randomUUID();
        JsonNode input = read(ComposedVideoCompiler.runInput(
                plan(Audio.VOICE_MALE, new Scene("một", PHOTO, null), new Scene("hai", null, "a cafe")), revision));

        assertThat(input.path("title").asText()).isEqualTo("Quán");
        assertThat(input.path("aspectRatio").asText()).isEqualTo("9:16");
        assertThat(input.path("audio").asText()).isEqualTo("VOICE_MALE");
        assertThat(input.path("scenes").get(0).path("uploadId").asText()).isEqualTo(PHOTO.toString());
        assertThat(input.path("scenes").get(1).path("prompt").asText()).isEqualTo("a cafe");
        assertThat(input.path("narration").asText()).isEqualTo("một\nhai");
        assertThat(input.path("voiceGender").asText()).isEqualTo("male");
        assertThat(input.path("sourceRevisionId").asText()).isEqualTo(revision.toString());
    }

    @Test
    void theJobParamsOfTheExamplePlanAreTheOnesTheWorkerTestRuns() throws IOException {
        JsonNode example = JSON.readTree(Path.of(System.getProperty("flowcortex.contracts.dir"),
                "examples", "composed-video-jobs.json").toFile());
        List<Scene> scenes = new ArrayList<>();
        for (JsonNode scene : example.path("plan").path("scenes")) {
            scenes.add(new Scene(scene.path("narration").asText(),
                    scene.has("uploadId") ? UUID.fromString(scene.path("uploadId").asText()) : null,
                    scene.path("prompt").asText(null)));
        }
        ComposedVideoPlan plan = ComposedVideoPlan.of(example.path("plan").path("title").asText(),
                Audio.valueOf(example.path("plan").path("audio").asText()), scenes);

        List<WorkflowStep> steps = ComposedVideoCompiler.compile(plan, MODEL);

        assertThat(params(steps, "still")).containsExactly(example.path("still").get(0), example.path("still").get(1),
                example.path("still").get(2));
        assertThat(params(steps, "concat_video")).containsExactly(example.path("concatVideo"));
    }

    @Test
    void aSceneLastsItsWordsAtThreeAndAHalfASecondWithinThreeToTwentySeconds() {
        assertThat(ComposedVideoCompiler.durationSec("một")).isEqualTo(3.0);
        assertThat(ComposedVideoCompiler.durationSec(words(10))).isEqualTo(3.4);
        assertThat(ComposedVideoCompiler.durationSec(words(68))).isEqualTo(19.9);
        assertThat(ComposedVideoCompiler.durationSec(words(150))).isEqualTo(20.0);
        assertThat(ComposedVideoCompiler.durationSec("")).isEqualTo(5.0);
        assertThat(ComposedVideoCompiler.durationSec("  ")).isEqualTo(5.0);
    }

    private static String words(int count) {
        return "từ ".repeat(count).strip();
    }

    private static ComposedVideoPlan plan(Audio audio, Scene... scenes) {
        return ComposedVideoPlan.of("Quán", audio, List.of(scenes));
    }

    private static String picture(String prompt) {
        return "{\"model\":\"" + MODEL + "\",\"prompt\":\"" + prompt + "\",\"aspectRatio\":\"9:16\"}";
    }

    private static String generated(String motion, int pictureOrder) {
        List<String> entries = new ArrayList<>();
        for (String extension : List.of("jpg", "png", "webp")) {
            entries.add("{\"stepOrder\":" + pictureOrder + ",\"outputName\":\"image-1." + extension
                    + "\",\"inputKey\":\"image\",\"optional\":true}");
        }
        return "{\"durationSec\":3.0,\"motion\":\"" + motion + "\",\"outputInputs\":["
                + String.join(",", entries) + "]}";
    }

    private static String clip(int motionOrder, int number) {
        return "{\"stepOrder\":" + motionOrder + ",\"outputName\":\"still.mp4\",\"inputKey\":\"clip_" + number + "\"}";
    }

    /** Each step as {@code "<order> <name> <type> <config>"}, the config compared as JSON. */
    private static void assertSteps(List<WorkflowStep> steps, String... expected) {
        assertThat(steps).hasSize(expected.length);
        for (int i = 0; i < expected.length; i++) {
            String[] parts = expected[i].split(" ", 4);
            WorkflowStep step = steps.get(i);
            assertThat(step.getStepOrder()).isEqualTo(Short.parseShort(parts[0]));
            assertThat(step.getName()).isEqualTo(parts[1]);
            assertThat(step.getType()).isEqualTo(parts[2]);
            assertThat(read(step.getConfig())).isEqualTo(read(parts[3]));
        }
    }

    /** The configs of one type without the keys the engine removes before a job is sent. */
    private static List<JsonNode> params(List<WorkflowStep> steps, String type) {
        return steps.stream().filter(step -> type.equals(step.getType())).map(step -> {
            ObjectNode config = (ObjectNode) read(step.getConfig());
            config.remove(List.of("outputInputs", "runInput"));
            return (JsonNode) config;
        }).toList();
    }

    private static JsonNode read(String json) {
        try {
            return JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}

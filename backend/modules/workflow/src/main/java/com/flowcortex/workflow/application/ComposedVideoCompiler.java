package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The engine steps of a validated scene plan, without any I/O: a voice step when a voice reads the plan, then per
 * scene a picture step (when it names no photo) and a motion step, then the join.
 */
final class ComposedVideoCompiler {

    static final String ASPECT_RATIO = "9:16";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final double WORDS_PER_SECOND = 3.5;
    private static final double BREATH_SECONDS = 0.5;
    private static final double MIN_SCENE_SECONDS = 3;
    private static final double MAX_SCENE_SECONDS = 20;
    private static final double SILENT_SCENE_SECONDS = 5;

    private ComposedVideoCompiler() {
    }

    /** The distinct photos of the plan in order of first use: the n-th is bound as {@code image_n}. */
    static List<UUID> uploadIds(ComposedVideoPlan plan) {
        return plan.scenes().stream().map(ComposedVideoPlan.Scene::uploadId).filter(Objects::nonNull).distinct()
                .toList();
    }

    /** The run's input: the approved plan, plus what the voice step reads. */
    static String runInput(ComposedVideoPlan plan, UUID sourceRevisionId) {
        ObjectNode input = JSON.createObjectNode();
        input.put("title", plan.title());
        input.put("aspectRatio", ASPECT_RATIO);
        input.put("audio", plan.audio().name());
        ArrayNode scenes = input.putArray("scenes");
        for (ComposedVideoPlan.Scene scene : plan.scenes()) {
            ObjectNode node = scenes.addObject();
            node.put("narration", scene.narration());
            if (scene.uploadId() != null) {
                node.put("uploadId", scene.uploadId().toString());
            } else {
                node.put("prompt", scene.prompt());
            }
        }
        input.put("narration", plan.scenes().stream().map(ComposedVideoPlan.Scene::narration)
                .collect(Collectors.joining("\n")));
        if (plan.audio() != ComposedVideoPlan.Audio.NONE) {
            input.put("voiceGender", plan.audio() == ComposedVideoPlan.Audio.VOICE_FEMALE ? "female" : "male");
        }
        input.put("sourceRevisionId", sourceRevisionId.toString());
        return input.toString();
    }

    static List<WorkflowStep> compile(ComposedVideoPlan plan, String imageModel) {
        List<WorkflowStep> steps = new ArrayList<>();
        boolean voiced = plan.audio() != ComposedVideoPlan.Audio.NONE;
        if (voiced) {
            ObjectNode config = JSON.createObjectNode();
            config.put("profile", "vi_voice_v1");
            config.putObject("payloadFields")
                    .put("script", "narration")
                    .put("voiceGender", "voiceGender")
                    .put("sourceRevisionId", "sourceRevisionId");
            add(steps, "voice", "generate_speech", config);
        }
        List<UUID> photos = uploadIds(plan);
        List<Integer> motionOrders = new ArrayList<>();
        for (int i = 0; i < plan.scenes().size(); i++) {
            ComposedVideoPlan.Scene scene = plan.scenes().get(i);
            int number = i + 1;
            ObjectNode motion = JSON.createObjectNode();
            // The join takes two clips or more, so the only scene of a plan is shown as two halves.
            boolean only = plan.scenes().size() == 1;
            double seconds = durationSec(scene.narration());
            motion.put("durationSec", only ? Math.round(seconds * 5) / 10.0 : seconds);
            motion.put("motion", number % 2 == 1 ? "zoom_in" : "zoom_out");
            if (scene.uploadId() != null) {
                motion.put(RunInputShape.RUN_INPUT_KEY, "image_" + (photos.indexOf(scene.uploadId()) + 1));
            } else {
                ObjectNode picture = JSON.createObjectNode();
                picture.put("model", imageModel);
                picture.put("prompt", scene.prompt());
                picture.put("aspectRatio", ASPECT_RATIO);
                int pictureOrder = add(steps, "picture_" + number, ImageGenStepExecutor.TYPE, picture);
                ArrayNode inputs = motion.putArray("outputInputs");
                // The picture's extension is known only once it is drawn; the one that was recorded is taken.
                for (String extension : List.of("jpg", "png", "webp")) {
                    entry(inputs, pictureOrder, "image-1." + extension, "image").put("optional", true);
                }
            }
            motionOrders.add(add(steps, "motion_" + number, "still", motion));
            if (only) {
                motionOrders.add(add(steps, "motion_2", "still", motion.deepCopy().put("motion", "zoom_out")));
            }
        }
        ObjectNode join = JSON.createObjectNode();
        join.put("aspectRatio", ASPECT_RATIO);
        join.put("durationPolicy", "match_audio");
        ArrayNode inputs = join.putArray("outputInputs");
        for (int i = 0; i < motionOrders.size(); i++) {
            entry(inputs, motionOrders.get(i), "still.mp4", "clip_" + (i + 1));
        }
        if (voiced) {
            entry(inputs, 1, "speech.wav", "narration");
        }
        add(steps, "join", "concat_video", join);
        return List.copyOf(steps);
    }

    /** How long a scene stays on screen, estimated from its narration and rounded to a tenth of a second. */
    static double durationSec(String narration) {
        if (narration.isBlank()) {
            return SILENT_SCENE_SECONDS;
        }
        double seconds = narration.strip().split("\\s+").length / WORDS_PER_SECOND + BREATH_SECONDS;
        return Math.min(MAX_SCENE_SECONDS, Math.max(MIN_SCENE_SECONDS, Math.round(seconds * 10) / 10.0));
    }

    private static ObjectNode entry(ArrayNode inputs, int stepOrder, String outputName, String inputKey) {
        return inputs.addObject().put("stepOrder", stepOrder).put("outputName", outputName).put("inputKey", inputKey);
    }

    /** Appends the step and returns its order. */
    private static int add(List<WorkflowStep> steps, String name, String type, ObjectNode config) {
        int order = steps.size() + 1;
        steps.add(new WorkflowStep(UUID.randomUUID(), ComposedVideoWorkflow.ID, (short) order, name, type, null,
                config.toString()));
        return order;
    }
}

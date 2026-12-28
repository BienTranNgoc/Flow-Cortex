package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntFunction;

/**
 * The file names each step type records as outputs, which {@code outputInputs} entries of later steps may take. An
 * empty set is a declaration that the type records no files; a type that is not listed is undeclared and is never
 * checked. Held equal to {@code contracts/step-file-outputs.json}, which the worker tests compare with the names its
 * handlers write.
 */
final class StepFileOutputs {

    private static final Map<String, Set<String>> DECLARED = declarations();
    private static final ObjectMapper READER = new ObjectMapper();

    private StepFileOutputs() {
    }

    /** The files {@code type} records, or empty when the type has no declaration. */
    static Optional<Set<String>> declared(String type) {
        return Optional.ofNullable(DECLARED.get(type));
    }

    /** Every declaration, types and names sorted. */
    static Map<String, Set<String>> all() {
        return DECLARED;
    }

    /**
     * The kind of a file name: {@code video} for {@code .mp4} and the bare name {@code video}, {@code audio} for
     * {@code .wav}, {@code .m4a}, {@code .mp3} and {@code audio}, {@code image} for {@code .jpg}, {@code .png},
     * {@code .webp} and {@code image}, {@code json} for {@code .json}. Any other name is a declaration error.
     */
    static String kindOf(String name) {
        String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name;
        return switch (extension) {
            case "mp4", "video" -> "video";
            case "wav", "m4a", "mp3", "audio" -> "audio";
            case "jpg", "png", "webp", "image" -> "image";
            case "json" -> "json";
            default -> throw new IllegalArgumentException("no file kind for the name '" + name + "'");
        };
    }

    /** The files {@code type} records with their kinds, sorted by name, or empty when the type is undeclared. */
    static Optional<List<StepTypesView.FileOutput>> outputs(String type) {
        return declared(type).map(names -> names.stream()
                .map(name -> new StepTypesView.FileOutput(name, kindOf(name))).toList());
    }

    /** An entry taking {@code file} from step {@code sourceOrder}, whose type records only {@code recorded}. */
    record Undeclared(String file, int sourceOrder, Set<String> recorded) {
    }

    /**
     * The first {@code outputInputs} entry of {@code config}, optional or not, that names a file its source step's
     * type declares it does not record. {@code recordedAt} gives the declared files of the step at an order, or
     * {@code null} when that step is undeclared or not known, so its entries are not checked. A config that is
     * not a JSON object, and an entry that is not well-formed, are left to the declaration rules.
     */
    static Optional<Undeclared> firstUndeclared(String config, IntFunction<Set<String>> recordedAt) {
        if (config == null || config.isBlank()) {
            return Optional.empty();
        }
        JsonNode mappings;
        try {
            JsonNode root = READER.readTree(config);
            mappings = root == null || !root.isObject() ? null : root.get("outputInputs");
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
        if (mappings == null || !mappings.isArray()) {
            return Optional.empty();
        }
        for (JsonNode mapping : mappings) {
            JsonNode order = mapping.get("stepOrder");
            JsonNode name = mapping.get("outputName");
            if (order == null || !order.isIntegralNumber() || !order.canConvertToInt() || order.intValue() < 1
                    || name == null || !name.isTextual()) {
                continue;
            }
            Set<String> recorded = recordedAt.apply(order.intValue());
            if (recorded != null && !recorded.contains(name.textValue())) {
                return Optional.of(new Undeclared(name.textValue(), order.intValue(), recorded));
            }
        }
        return Optional.empty();
    }

    private static Map<String, Set<String>> declarations() {
        Map<String, Set<String>> types = new TreeMap<>();
        types.put(HumanSteps.APPROVAL_CHECKPOINT, Set.of());
        types.put(HumanSteps.QA_REVIEW, Set.of());
        types.put("align_audio", Set.of("aligned-speech.wav", "alignment-manifest.json"));
        types.put("caption_burn", Set.of("preview.png", "video.mp4"));
        types.put("clean_overlay", Set.of("clean.png"));
        types.put("clip_frames", Set.of("frames.jpg"));
        types.put("compose_dub", Set.of("video.mp4"));
        types.put("compose_sales_dub", Set.of("dubbed.mp4"));
        types.put("concat_video", Set.of("video.mp4"));
        types.put("contact_sheet", Set.of("sheet.jpg"));
        types.put("derive", Set.of("derive.mp4"));
        types.put("detect_shots", Set.of());
        types.put("echo", Set.of());
        types.put("extract_audio", Set.of("source-audio.wav"));
        types.put("fail", Set.of());
        types.put("fetch_video", Set.of("audio", "video"));
        types.put("flip", Set.of("flip.mp4"));
        types.put("generate_script", Set.of());
        types.put("generate_speech", Set.of("manifest.json", "speech.wav"));
        types.put("generate_storyboard", Set.of());
        types.put("generate_video", Set.of("clip.mp4", "manifest.json"));
        types.put("grade_match", Set.of("graded.mp4", "ungraded.mp4"));
        types.put("hear_speech", Set.of());
        types.put(ImageGenStepExecutor.TYPE, imageGenNames());
        types.put("ingest_image", Set.of("image"));
        types.put("ingest_video", Set.of("video"));
        types.put("inspect", Set.of());
        types.put("probe", Set.of("video-details.json"));
        types.put("reframe", Set.of("reframe.mp4"));
        types.put("timeline_audio", Set.of("timeline.mp3"));
        types.put("render_video", Set.of("manifest.json", "video.mp4"));
        types.put("separate_audio", Set.of("no_vocals.m4a", "vocals.m4a"));
        types.put("still", Set.of("still.mp4"));
        types.put("transcribe", Set.of());
        types.put("translate", Set.of());
        types.put("tts", Set.of("voice-manifest.json", "voice.wav"));
        types.replaceAll((type, names) -> Collections.unmodifiableSet(new TreeSet<>(names)));
        return Collections.unmodifiableMap(types);
    }

    /** The name set cannot be variable, so every image-1..4 name in each of the three sniffed formats is declared. */
    private static Set<String> imageGenNames() {
        Set<String> names = new TreeSet<>();
        for (int n = 1; n <= 4; n++) {
            for (String ext : new String[] {"jpg", "png", "webp"}) {
                names.add("image-" + n + "." + ext);
            }
        }
        return names;
    }
}

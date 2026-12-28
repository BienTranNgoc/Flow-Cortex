package com.flowcortex.workflow.application;

import com.flowcortex.workflow.application.StepTypesView.FileSlot;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The file inputs each step type reads from earlier steps through {@code outputInputs}, as the worker handlers accept
 * them. A type with an empty list reads no file; a type that is not listed is undeclared, so its references stay in
 * Advanced JSON. Held equal to {@code contracts/step-file-ports.json}, which the worker test
 * {@code worker/tests/test_step_file_ports.py} drives each handler with.
 *
 * <p>Handler lines this table was confirmed against (worker/src/flowcortex_worker/handlers):
 * <ul>
 * <li>inspect.py:29, contact_sheet.py:46, detect_shots.py:21, flip.py:42, reframe.py:101, derive.py:382,
 * caption_burn.py:32, clip_frames.py: {@code set(inputs) != {"video"}}, exactly one video.</li>
 * <li>still.py:55, clean_overlay.py:34: {@code set(inputs) != {"image"}}, exactly one image.</li>
 * <li>grade_match.py:25,112: {@code shot_1} required, {@code shot_2} optional, nothing else; clips are probed as video
 * (probe_clip, :121).</li>
 * <li>concat_video.py: {@code clip_1..clip_N}, N 2..21, contiguous; {@code narration} is an optional role checked
 * with require_audio.</li>
 * <li>timeline_audio.py: {@code clip_1..clip_N}, N 1..200, voice files placed on one track.</li>
 * <li>hear_speech.py: exactly one {@code audio}, one voice line.</li>
 * <li>align_audio.py:21,59: exactly one {@code speech}, audio.</li>
 * <li>probe.py:37, extract_audio.py:22: {@code media}, the run-bound upload (assembly/inputs.py:11-18), so optional
 * with {@code runUpload}.</li>
 * <li>separate_audio.py:33 with _audio_input.py:19-26: {@code audio} else the bound {@code media}; the published key is
 * {@code audio} so a reference never collides with the upload key.</li>
 * <li>compose_dub.py:32-37,122-134: {@code voice} required (require_audio, :63); the picture is {@code video} else the
 * bound {@code media} (require_video, :60), so {@code video} is optional with {@code runUpload}; {@code background}
 * and {@code effects} are optional audio (:65-67).</li>
 * <li>transcribe.py: the bound {@code media} for the clip's length, and {@code audio}, its speech track.</li>
 * <li>compose_sales_dub.py: the bound {@code media} (the picture), {@code music}, {@code manifest} (the voiced lines,
 * json) and {@code voice}, which the handler asks for only when the manifest lists a voiced line.</li>
 * <li>render_video.py:32,300-340: {@code image_1..image_n}, n 1..10, run-bound (assembly/inputs.py:11-18), so optional
 * with {@code runUpload}; {@code speech} required (audio); {@code generated_video_1} required and
 * {@code generated_video_2} optional (video); {@code mc} and {@code background} are tolerated auxiliary keys
 * (:300,324,330) that the handler never reads. Their kinds come from AdVideoService.java:259-266, which uploads both
 * as images, and they are not run-bound keys, so {@code runUpload} is false.</li>
 * </ul>
 */
final class StepFileInputs {

    private static final Map<String, List<FileSlot>> DECLARED = declarations();

    private StepFileInputs() {
    }

    /** The slots of {@code type}, an empty list when it reads no file, or empty when the type is undeclared. */
    static Optional<List<FileSlot>> declared(String type) {
        return Optional.ofNullable(DECLARED.get(type));
    }

    private static FileSlot plain(String key, boolean required, boolean runUpload, String... kinds) {
        return new FileSlot(key, false, required ? 1 : 0, 1, required, List.of(kinds), runUpload);
    }

    private static FileSlot numbered(String key, int min, int max, boolean required, boolean runUpload,
            String... kinds) {
        return new FileSlot(key, true, min, max, required, List.of(kinds), runUpload);
    }

    private static Map<String, List<FileSlot>> declarations() {
        Map<String, List<FileSlot>> types = new TreeMap<>();
        for (String type : List.of("inspect", "contact_sheet", "detect_shots", "flip", "reframe", "derive",
                "caption_burn", "clip_frames")) {
            types.put(type, List.of(plain("video", true, false, "video")));
        }
        for (String type : List.of("still", "clean_overlay")) {
            types.put(type, List.of(plain("image", true, false, "image")));
        }
        types.put("grade_match", List.of(numbered("shot", 1, 2, true, false, "video")));
        types.put("concat_video", List.of(numbered("clip", 2, 21, true, false, "video"),
                plain("narration", false, false, "audio")));
        types.put("timeline_audio", List.of(numbered("clip", 1, 200, true, false, "audio")));
        types.put("hear_speech", List.of(plain("audio", true, false, "audio")));
        types.put("align_audio", List.of(plain("speech", true, false, "audio")));
        for (String type : List.of("probe", "extract_audio")) {
            types.put(type, List.of(plain("media", false, true, "video", "audio")));
        }
        types.put("separate_audio", List.of(plain("audio", false, true, "audio", "video")));
        types.put("compose_dub", List.of(plain("voice", true, false, "audio"),
                plain("video", false, true, "video"), plain("background", false, false, "audio"),
                plain("effects", false, false, "audio")));
        types.put("transcribe", List.of(plain("media", false, true, "video"), plain("audio", true, false, "audio")));
        types.put("compose_sales_dub", List.of(plain("media", false, true, "video"),
                plain("music", true, false, "audio"), plain("manifest", true, false, "json"),
                plain("voice", false, false, "audio")));
        types.put("render_video", List.of(numbered("image", 0, 10, false, true, "image"),
                plain("speech", true, false, "audio"), numbered("generated_video", 1, 2, true, false, "video"),
                plain("mc", false, false, "image"), plain("background", false, false, "image")));
        for (String type : List.of("fetch_video", "ingest_video", "ingest_image", "echo", "fail", "translate", "tts",
                HumanSteps.APPROVAL_CHECKPOINT, HumanSteps.QA_REVIEW)) {
            types.put(type, List.of());
        }
        return Collections.unmodifiableMap(types);
    }
}

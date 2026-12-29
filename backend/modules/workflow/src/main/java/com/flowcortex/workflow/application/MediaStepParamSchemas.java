package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.List;

/**
 * The params schemas of the media step types, each derived key by key from the Python handler that reads it
 * ({@code worker/src/flowcortex_worker}). Java passes a media step's whole config to the worker except
 * {@code outputInputs}, so every schema is open (a key it does not list still saves) except {@code clean_overlay},
 * whose reader refuses unknown keys. A bound, choice or {@code required} is declared only where the handler refuses a
 * value outside it; a check that depends on another key (a window's end above its start, {@code render_video}'s
 * {@code mode}, {@code derive}'s {@code effect}) stays with the worker. {@code worker/tests/test_step_param_schemas.py}
 * keeps these in step with the handlers through {@code contracts/step-param-schemas.json}.
 */
final class MediaStepParamSchemas {

    private static final List<String> DURATION_POLICIES = List.of("match_audio", "match_video", "pad", "warn");

    /** {@code captions/fonts.py} {@code ALLOWED_FONTS}: the worker refuses a family outside it. */
    private static final List<String> CAPTION_FONTS = List.of("DejaVu Sans", "Montserrat", "Open Sans", "Quicksand",
            "Be Vietnam Pro", "Roboto", "Inter", "Nunito", "Mulish", "Barlow", "Oswald", "Anton", "Bungee",
            "Paytone One", "Chakra Petch", "Pacifico", "Lobster", "Charm", "Patrick Hand", "Itim", "Mali",
            "Pangolin", "Sriracha", "Baloo 2", "Tilt Neon", "Neonderthaw", "Grenze Gotisch", "Sedgwick Ave Display",
            "Bangers", "Bungee Inline", "Bungee Shade", "Kablammo");

    private MediaStepParamSchemas() {
    }

    /**
     * The {@code outputInputs} list a remote step and {@code image.gen} read: the files it takes from earlier steps.
     * The declaration rule ({@code StoredWithOutputsResolver.declarationFault}) judges it first; the items stay open
     * because that rule ignores keys it does not know.
     */
    static ParamField outputInputs() {
        return ParamField.list("outputInputs", false,
                ParamField.integer("stepOrder").asRequired().atLeast(1),
                ParamField.text("outputName").asRequired(),
                ParamField.text("inputKey").asRequired(),
                ParamField.bool("optional"));
    }

    /** A step that reads no config key and only takes files: it lists {@code outputInputs} alone. */
    static StepParamSchema filesOnly() {
        return StepParamSchema.open(outputInputs());
    }

    /** {@code handlers/probe.py}. */
    static StepParamSchema probe() {
        return StepParamSchema.open(
                ParamField.integer("maxDurationMs").atLeast(1),
                ParamField.bool("requireAudio").withDefault(false),
                outputInputs());
    }

    /** {@code handlers/align_audio.py}: the profile must be {@code vi_voice_v1} and the target is above 0. */
    static StepParamSchema alignAudio() {
        return StepParamSchema.open(
                ParamField.choice("profile", List.of("vi_voice_v1")).asRequired(),
                ParamField.number("targetDurationSeconds").asRequired(),
                outputInputs());
    }

    /**
     * {@code handlers/render_video.py}. A {@code draft} or {@code final} profile also needs {@code mode}
     * ({@code render/document.py}), which depends on the profile, so it is not required here.
     */
    static StepParamSchema renderVideo() {
        return StepParamSchema.open(
                ParamField.choice("profile", List.of("vertical_ad_v1", "vertical_ad_v2", "draft", "final"))
                        .asRequired(),
                ParamField.choice("mode", List.of("plan", "render")),
                outputInputs());
    }

    /** {@code handlers/separate_audio.py}. */
    static StepParamSchema separateAudio() {
        return StepParamSchema.open(
                ParamField.choice("stems", List.of("vocals", "no_vocals", "both")).withDefault("no_vocals"),
                outputInputs());
    }

    /** {@code handlers/compose_dub.py}, {@code assembly/duration.py}. */
    static StepParamSchema composeDub() {
        return StepParamSchema.open(
                ParamField.choice("durationPolicy", DURATION_POLICIES).withDefault("match_audio"),
                ParamField.bool("videoAudioAsBackground").withDefault(false),
                // The voice is brought to its loudness target also when nothing is mixed with it.
                ParamField.bool("filmMix").withDefault(false),
                outputInputs());
    }

    /** {@code handlers/transcribe.py}: the one language the worker reads. */
    static StepParamSchema transcribe() {
        return StepParamSchema.open(ParamField.choice("language", List.of("zh")).withDefault("zh"), outputInputs());
    }

    /** {@code handlers/compose_sales_dub.py}: a blank label or one with a line break is refused by the worker only. */
    static StepParamSchema composeSalesDub() {
        return StepParamSchema.open(ParamField.text("label").withMaxLength(64).withDefault("Lồng tiếng AI"),
                outputInputs());
    }

    /** {@code handlers/inspect.py}: {@code faces: true} is refused at run time, so only the kind is declared. */
    static StepParamSchema inspect() {
        return StepParamSchema.open(ParamField.bool("faces").withDefault(false), outputInputs());
    }

    /** {@code handlers/contact_sheet.py}. */
    static StepParamSchema contactSheet() {
        return StepParamSchema.open(
                ParamField.integer("stepMs").asRequired().atLeast(1),
                ParamField.integer("maxFrames").asRequired().between(1, 60),
                outputInputs());
    }

    /**
     * {@code handlers/detect_shots.py}. {@code srcOutMs} must be above {@code srcInMs}, a cross-field check the
     * handler keeps.
     */
    static StepParamSchema detectShots() {
        return StepParamSchema.open(
                ParamField.number("srcInMs").asRequired().atLeast(0),
                ParamField.number("srcOutMs").asRequired(),
                ParamField.number("threshold").asRequired().between(0, 100),
                outputInputs());
    }

    /** {@code video_ops/still.py} {@code check_params}. */
    static StepParamSchema still() {
        return StepParamSchema.open(
                ParamField.number("durationSec").between(1, 60).withDefault(5.0),
                ParamField.integer("fps").between(1, 60).withDefault(30),
                ParamField.choice("motion", List.of("zoom_in", "zoom_out", "none")).withDefault("zoom_in"),
                outputInputs());
    }

    /** {@code video_ops/reframe.py} {@code check_params}; {@code endSec} above {@code startSec} stays with the handler. */
    static StepParamSchema reframe() {
        return StepParamSchema.open(
                ParamField.choice("aspectRatio", List.of("9:16", "1:1", "4:5", "16:9")).withDefault("9:16"),
                ParamField.choice("cropMode", List.of("fit", "crop")).withDefault("fit"),
                ParamField.number("startSec").atLeast(0),
                ParamField.number("endSec").atLeast(0),
                outputInputs());
    }

    /**
     * {@code handlers/derive.py}, {@code video_ops/effects.py}, {@code video_ops/stabilize.py}. {@code opParams.effect}
     * is needed only by the {@code effect} op, so it is not required; {@code boxes} and {@code sheet} are the
     * {@code reframe} op's.
     */
    static StepParamSchema derive() {
        return StepParamSchema.open(
                ParamField.choice("op", List.of("cut", "effect", "stabilize", "reframe")).asRequired(),
                ParamField.bool("keepAudio").withDefault(true),
                ParamField.number("srcInMs").atLeast(0),
                ParamField.number("srcOutMs").atLeast(0),
                ParamField.object("opParams", false,
                        ParamField.choice("effect", List.of("flash", "zoom", "shake", "glitch", "slowmo")),
                        ParamField.integer("smoothing").between(0, 1000).withDefault(10),
                        ParamField.integer("optzoom").between(0, 2).withDefault(1),
                        ParamField.json("boxes"),
                        ParamField.object("sheet", false)),
                outputInputs());
    }

    /**
     * {@code handlers/grade_match.py}, {@code video_ops/grade.py}. {@code targetIn} and {@code targetOut} are
     * {@code {y, u, v}} objects of numbers 0 to 255, and the reader takes {@code null} for the whole side and for each
     * channel, which a typed field would refuse; they stay {@code json}.
     */
    // shortcut: no typed y/u/v fields because a field cannot say "or null", upgrade when the builder draws this form
    static StepParamSchema gradeMatch() {
        return StepParamSchema.open(
                ParamField.integer("trimMs").asRequired().atLeast(1),
                ParamField.json("targetIn"),
                ParamField.json("targetOut"),
                outputInputs());
    }

    /** {@code handlers/concat_video.py}. */
    static StepParamSchema concatVideo() {
        return StepParamSchema.open(
                ParamField.choice("aspectRatio", List.of("16:9", "9:16", "1:1")).withDefault("16:9"),
                ParamField.bool("dropAudio").withDefault(false),
                ParamField.choice("durationPolicy", DURATION_POLICIES).withDefault("match_audio"),
                ParamField.choice("fit", List.of("pad", "cover")).withDefault("pad"),
                // One number of at least 0.1 per clip, in clip order; the worker checks the list.
                ParamField.json("clipSeconds"),
                // {"clip", "text"} for each input that is a picture, by its number; the worker checks the list.
                ParamField.json("cards"),
                outputInputs());
    }

    /** {@code handlers/timeline_audio.py}: which clips are placed, and where, the worker checks against its inputs. */
    static StepParamSchema timelineAudio() {
        return StepParamSchema.open(
                ParamField.number("trackSec").asRequired().between(0, 1800),
                ParamField.list("clips", false,
                        ParamField.text("input").asRequired(),
                        ParamField.number("start").asRequired().atLeast(0),
                        ParamField.number("speedUp").between(1, 2))
                        .asRequired(),
                outputInputs());
    }

    /** {@code handlers/hear_speech.py}. */
    static StepParamSchema hearSpeech() {
        return StepParamSchema.open(
                ParamField.choice("language", List.of("vi", "en")).asRequired(),
                outputInputs());
    }

    /** {@code handlers/clip_frames.py}: the worker checks that the times are 2 or more rising whole numbers. */
    static StepParamSchema clipFrames() {
        return StepParamSchema.open(
                ParamField.list("atMs", false).asRequired().withMaxItems(6),
                outputInputs());
    }

    /**
     * {@code handlers/caption_burn.py}, {@code captions/ass.py}, {@code captions/style.py}. The reader skips a word
     * without a numeric {@code start} and {@code end}, turns {@code word} into text and {@code lineBreak} and
     * {@code style.bold} into a truth value, so those keys are published as {@code json} (no type check); so is
     * {@code shadow}, which is absent, {@code null} or {@code {color}}. {@code backdropColor} is needed exactly when
     * {@code backdrop} is {@code custom}, a cross-field check the handler keeps.
     */
    static StepParamSchema captionBurn() {
        return StepParamSchema.open(
                ParamField.list("words", false,
                        ParamField.json("start"),
                        ParamField.json("end"),
                        ParamField.json("word"),
                        ParamField.json("lineBreak")).asRequired(),
                ParamField.number("startOffset").withDefault(0),
                ParamField.object("style", false,
                        ParamField.choice("fontFamily", CAPTION_FONTS).withDefault("DejaVu Sans"),
                        ParamField.number("fontSizePct").between(1, 20).withDefault(84 * 100.0 / 1920),
                        ParamField.number("marginPct").between(0, 45).withDefault(300 * 100.0 / 1920),
                        ParamField.choice("highlightMode", List.of("sweep", "jump", "off")).withDefault("sweep"),
                        ParamField.text("textColor").withDefault("#FFFFFF"),
                        ParamField.text("highlightColor").withDefault("#FFE000"),
                        ParamField.choice("backdrop",
                                List.of("none", "dark_soft", "dark_solid", "light_solid", "custom"))
                                .withDefault("none"),
                        ParamField.text("backdropColor"),
                        ParamField.text("outlineColor").withDefault("#000000"),
                        ParamField.choice("outlineWidth", List.of("none", "thin", "medium", "thick"))
                                .withDefault("medium"),
                        ParamField.json("shadow"),
                        ParamField.integer("maxSyllablesPerLine").between(2, 8).withDefault(4),
                        ParamField.json("bold"),
                        ParamField.choice("position", List.of("top", "middle", "bottom")).withDefault("bottom")),
                ParamField.bool("preview").withDefault(true),
                outputInputs());
    }

    /**
     * {@code overlay/params.py}: the only media reader that refuses an unknown key, and the only one whose list items
     * are exactly {@code x, y, w, h}, each 0 to 1. {@code customRegions} is needed only when {@code region} is
     * {@code manual}, so it is not required.
     */
    static StepParamSchema cleanOverlay() {
        return StepParamSchema.closed(
                ParamField.choice("region", List.of("auto", "manual")).withDefault("auto"),
                ParamField.integer("strength").between(1, 5).withDefault(3),
                ParamField.bool("extractText").withDefault(false),
                ParamField.list("customRegions", true,
                        ParamField.number("x").asRequired().between(0, 1),
                        ParamField.number("y").asRequired().between(0, 1),
                        ParamField.number("w").asRequired().between(0, 1),
                        ParamField.number("h").asRequired().between(0, 1)),
                outputInputs());
    }
}

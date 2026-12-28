package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.ParamField.Kind;
import com.flowcortex.workflow.api.StepParamSchema;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The schemas of the types the Python worker or a provider reads: each key, bound and choice is the one the reader
 * refuses outside of (worker handlers under {@code worker/src/flowcortex_worker}, {@code ProviderStepExecutor}).
 */
class MediaStepParamSchemasTest {

    private static final List<String> OUTPUT_INPUT_TYPES = List.of("probe", "extract_audio", "align_audio",
            "render_video", "separate_audio", "compose_dub", "inspect", "contact_sheet", "detect_shots", "still",
            "flip", "reframe", "derive", "grade_match", "concat_video", "caption_burn", "clean_overlay",
            "transcribe", "compose_sales_dub");
    private static final List<String> NO_CONFIG_TYPES = List.of("echo", "fail", "translate", "tts", "ingest_video",
            "ingest_image", "load_template", "APPROVAL_CHECKPOINT");
    private static final String ENTRY = "{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"video\"}";

    private static StepParamSchema schema(String type) {
        return StepParamSchemas.schemaOf(type);
    }

    private static ParamField field(String type, String key) {
        return schema(type).fields().stream().filter(f -> f.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError(type + " declares no '" + key + "'"));
    }

    private static ParamField inner(ParamField parent, String key) {
        return parent.fields().stream().filter(f -> f.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError(parent.key() + " declares no '" + key + "'"));
    }

    private static String fault(String type, String config) {
        return StepConfigRules.schemaFault(type, config, StepParamSchemas::schemaOf);
    }

    private static void accepts(String type, String config) {
        assertThat(fault(type, config)).as("%s %s", type, config).isNull();
    }

    private static void refuses(String type, String config, String expected) {
        assertThat(fault(type, config)).as("%s %s", type, config).isEqualTo(expected);
    }

    @Test
    void typesThatReadNoConfigAreOpenWithNoFields() {
        for (String type : NO_CONFIG_TYPES) {
            assertThat(schema(type).declared()).as(type).isTrue();
            assertThat(schema(type).closed()).as(type).isFalse();
            assertThat(schema(type).fields()).as(type).isEmpty();
            accepts(type, "{\"anything\":1}");
        }
    }

    @Test
    void everyRemoteTypeListsTheOutputInputsListWithItsItemFields() {
        for (String type : OUTPUT_INPUT_TYPES) {
            ParamField outputInputs = field(type, "outputInputs");
            assertThat(outputInputs.kind()).as(type).isEqualTo(Kind.LIST);
            assertThat(outputInputs.required()).as(type).isFalse();
            assertThat(outputInputs.fields()).extracting(ParamField::key)
                    .containsExactly("stepOrder", "outputName", "inputKey", "optional");
            assertThat(inner(outputInputs, "stepOrder").kind()).isEqualTo(Kind.INTEGER);
            assertThat(inner(outputInputs, "stepOrder").required()).isTrue();
            assertThat(inner(outputInputs, "stepOrder").min()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(inner(outputInputs, "outputName").required()).isTrue();
            assertThat(inner(outputInputs, "inputKey").required()).isTrue();
            assertThat(inner(outputInputs, "optional").kind()).isEqualTo(Kind.BOOLEAN);
            assertThat(inner(outputInputs, "optional").required()).isFalse();
            assertThat(schema(type).declared()).isTrue();
        }
        assertThat(schema("extract_audio").fields()).extracting(ParamField::key).containsExactly("outputInputs");
        assertThat(schema("flip").fields()).extracting(ParamField::key).containsExactly("outputInputs");
    }

    @Test
    void anOutputInputsEntryOfTheWrongShapeIsRefusedWithItsIndexedPath() {
        refuses("flip", "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\"}]}",
                "outputInputs[0].inputKey: REQUIRED");
        refuses("flip", "{\"outputInputs\":[\"x\"]}", "outputInputs[0]: WRONG_TYPE (object)");
        accepts("flip", "{\"outputInputs\":[" + ENTRY + ",{\"stepOrder\":2,\"outputName\":\"a\",\"inputKey\":\"b\","
                + "\"optional\":true,\"extra\":1}]}");
    }

    @Test
    void theExistingOutputInputsRuleStillAnswersBeforeTheSchema() {
        String config = "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\"}]}";
        String declaration = StoredWithOutputsResolver.declarationFault(config, 2);

        assertThat(declaration).isEqualTo("outputInputs.inputKey must be a non-empty string");
    }

    @Test
    void probeReadsAMinimumDurationAndRequireAudio() {
        assertThat(field("probe", "maxDurationMs").kind()).isEqualTo(Kind.INTEGER);
        assertThat(field("probe", "maxDurationMs").min()).isEqualByComparingTo("1");
        assertThat(field("probe", "requireAudio").kind()).isEqualTo(Kind.BOOLEAN);
        assertThat(field("probe", "requireAudio").defaultValue()).isEqualTo(false);
        refuses("probe", "{\"maxDurationMs\":0}", "maxDurationMs: OUT_OF_RANGE (at least 1)");
    }

    @Test
    void alignAudioRequiresItsProfileAndAPositiveTarget() {
        assertThat(field("align_audio", "profile").required()).isTrue();
        assertThat(field("align_audio", "profile").choices()).containsExactly("vi_voice_v1");
        assertThat(field("align_audio", "targetDurationSeconds").required()).isTrue();
        assertThat(field("align_audio", "targetDurationSeconds").kind()).isEqualTo(Kind.NUMBER);
        refuses("align_audio", "{\"targetDurationSeconds\":5}", "profile: REQUIRED");
        accepts("align_audio", "{\"profile\":\"vi_voice_v1\",\"targetDurationSeconds\":5.5}");
    }

    @Test
    void renderVideoTakesFourProfilesAndTheModeOnlyForAProject() {
        assertThat(field("render_video", "profile").required()).isTrue();
        assertThat(field("render_video", "profile").choices())
                .containsExactly("vertical_ad_v1", "vertical_ad_v2", "draft", "final");
        assertThat(field("render_video", "mode").required()).isFalse();
        assertThat(field("render_video", "mode").choices()).containsExactly("plan", "render");
        accepts("render_video", "{\"profile\":\"vertical_ad_v1\"}");
    }

    @Test
    void separateAudioDeclaresItsStemsChoice() {
        assertThat(schema("separate_audio").closed()).isFalse();
        assertThat(field("separate_audio", "stems").choices()).containsExactly("vocals", "no_vocals", "both");
        assertThat(field("separate_audio", "stems").defaultValue()).isEqualTo("no_vocals");
        refuses("separate_audio", "{\"stems\":\"drums\"}", "stems: NOT_IN_LIST (vocals, no_vocals, both)");
    }

    @Test
    void transcribeReadsChineseOnlyAndComposeSalesDubTakesAShortLabel() {
        assertThat(field("transcribe", "language").choices()).containsExactly("zh");
        assertThat(field("transcribe", "language").defaultValue()).isEqualTo("zh");
        refuses("transcribe", "{\"language\":\"en\"}", "language: NOT_IN_LIST (zh)");
        assertThat(field("compose_sales_dub", "label").defaultValue()).isEqualTo("Lồng tiếng AI");
        assertThat(field("compose_sales_dub", "label").maxLength()).isEqualTo(64);
        accepts("compose_sales_dub", "{\"label\":\"" + "a".repeat(64) + "\"}");
        assertThat(fault("compose_sales_dub", "{\"label\":\"" + "a".repeat(65) + "\"}")).startsWith("label: ");
    }

    @Test
    void composeDubAndConcatVideoShareTheDurationPolicy() {
        for (String type : List.of("compose_dub", "concat_video")) {
            assertThat(field(type, "durationPolicy").choices())
                    .containsExactly("match_audio", "match_video", "pad", "warn");
            assertThat(field(type, "durationPolicy").defaultValue()).isEqualTo("match_audio");
        }
        assertThat(field("compose_dub", "videoAudioAsBackground").defaultValue()).isEqualTo(false);
        assertThat(field("concat_video", "dropAudio").defaultValue()).isEqualTo(false);
        assertThat(field("concat_video", "aspectRatio").choices()).containsExactly("16:9", "9:16", "1:1");
        assertThat(field("concat_video", "aspectRatio").defaultValue()).isEqualTo("16:9");
    }

    @Test
    void inspectDeclaresFacesAsABoolean() {
        assertThat(field("inspect", "faces").kind()).isEqualTo(Kind.BOOLEAN);
        assertThat(field("inspect", "faces").defaultValue()).isEqualTo(false);
    }

    @Test
    void contactSheetRequiresAStepAndABoundedFrameCount() {
        assertThat(field("contact_sheet", "stepMs").required()).isTrue();
        assertThat(field("contact_sheet", "stepMs").min()).isEqualByComparingTo("1");
        assertThat(field("contact_sheet", "maxFrames").required()).isTrue();
        refuses("contact_sheet", "{\"stepMs\":1000,\"maxFrames\":61}", "maxFrames: OUT_OF_RANGE (1..60)");
        refuses("contact_sheet", "{\"stepMs\":1000,\"maxFrames\":0}", "maxFrames: OUT_OF_RANGE (1..60)");
        accepts("contact_sheet", "{\"stepMs\":1000,\"maxFrames\":60}");
    }

    @Test
    void detectShotsRequiresAWindowAndAThresholdOfZeroTo100() {
        assertThat(field("detect_shots", "srcInMs").min()).isEqualByComparingTo("0");
        assertThat(field("detect_shots", "srcOutMs").required()).isTrue();
        assertThat(field("detect_shots", "threshold").min()).isEqualByComparingTo("0");
        assertThat(field("detect_shots", "threshold").max()).isEqualByComparingTo("100");
        refuses("detect_shots", "{\"srcInMs\":0,\"srcOutMs\":1000,\"threshold\":101}",
                "threshold: OUT_OF_RANGE (0..100)");
    }

    @Test
    void stillReadsDurationFpsAndMotionWithTheirDefaults() {
        assertThat(field("still", "durationSec").defaultValue()).isEqualTo(5.0);
        assertThat(field("still", "fps").defaultValue()).isEqualTo(30);
        assertThat(field("still", "motion").choices()).containsExactly("zoom_in", "zoom_out", "none");
        assertThat(field("still", "motion").defaultValue()).isEqualTo("zoom_in");
        accepts("still", "{\"fps\":30,\"legacyKey\":1}");
        refuses("still", "{\"fps\":61}", "fps: OUT_OF_RANGE (1..60)");
        refuses("still", "{\"durationSec\":0.5}", "durationSec: OUT_OF_RANGE (1..60)");
    }

    @Test
    void reframeReadsRatioCropModeAndANonNegativeWindowInSeconds() {
        assertThat(field("reframe", "aspectRatio").choices()).containsExactly("9:16", "1:1", "4:5", "16:9");
        assertThat(field("reframe", "cropMode").choices()).containsExactly("fit", "crop");
        assertThat(field("reframe", "startSec").min()).isEqualByComparingTo("0");
        assertThat(field("reframe", "endSec").required()).isFalse();
    }

    @Test
    void deriveRequiresItsOpAndDeclaresTheOpParamsItReads() {
        assertThat(field("derive", "op").required()).isTrue();
        assertThat(field("derive", "op").choices()).containsExactly("cut", "effect", "stabilize", "reframe");
        assertThat(field("derive", "keepAudio").defaultValue()).isEqualTo(true);
        ParamField opParams = field("derive", "opParams");
        assertThat(opParams.kind()).isEqualTo(Kind.OBJECT);
        assertThat(opParams.closed()).isFalse();
        assertThat(inner(opParams, "effect").choices()).containsExactly("flash", "zoom", "shake", "glitch", "slowmo");
        assertThat(inner(opParams, "effect").required()).isFalse();
        assertThat(inner(opParams, "smoothing").min()).isEqualByComparingTo("0");
        assertThat(inner(opParams, "smoothing").max()).isEqualByComparingTo("1000");
        assertThat(inner(opParams, "optzoom").max()).isEqualByComparingTo("2");
        refuses("derive", "{\"op\":\"stabilize\",\"opParams\":{\"smoothing\":1001}}",
                "opParams.smoothing: OUT_OF_RANGE (0..1000)");
    }

    @Test
    void gradeMatchRequiresAPositiveTrimAndTakesTheTargetsAsAnyValue() {
        assertThat(field("grade_match", "trimMs").required()).isTrue();
        assertThat(field("grade_match", "trimMs").min()).isEqualByComparingTo("1");
        assertThat(field("grade_match", "targetIn").kind()).isEqualTo(Kind.JSON);
        assertThat(field("grade_match", "targetOut").kind()).isEqualTo(Kind.JSON);
        accepts("grade_match", "{\"trimMs\":300,\"targetIn\":{\"y\":null,\"u\":128}}");
    }

    @Test
    void concatVideoPadsUnlessItIsAskedToCoverAndTakesALengthPerClip() {
        assertThat(field("concat_video", "fit").choices()).containsExactly("pad", "cover");
        assertThat(field("concat_video", "fit").defaultValue()).isEqualTo("pad");
        accepts("concat_video", "{\"fit\":\"cover\",\"clipSeconds\":[4,6.5]}");
        assertThat(field("concat_video", "clipSeconds").required()).isFalse();
        accepts("concat_video", "{\"clipSeconds\":[4,3],\"cards\":[{\"clip\":2,\"text\":\"a\"}]}");
        assertThat(field("concat_video", "cards").required()).isFalse();
        refuses("concat_video", "{\"fit\":\"stretch\"}", "fit: NOT_IN_LIST (pad, cover)");
    }

    @Test
    void timelineAudioPlacesEachNamedClipOnATrackOfAGivenLength() {
        accepts("timeline_audio", "{\"trackSec\":12.5,\"clips\":[{\"input\":\"clip_1\",\"start\":0,"
                + "\"speedUp\":1.2}]}");
        assertThat(field("timeline_audio", "trackSec").required()).isTrue();
        assertThat(field("timeline_audio", "clips").required()).isTrue();
    }

    @Test
    void hearSpeechHearsVietnameseOrEnglishOnly() {
        accepts("hear_speech", "{\"language\":\"vi\"}");
        accepts("hear_speech", "{\"language\":\"en\"}");
        refuses("hear_speech", "{\"language\":\"zh\"}", "language: NOT_IN_LIST (vi, en)");
        refuses("hear_speech", "{}", "language: REQUIRED");
    }

    @Test
    void clipFramesNeedsItsTimesAndTakesAtMostSix() {
        accepts("clip_frames", "{\"atMs\":[500,1500,2500,3500]}");
        refuses("clip_frames", "{}", "atMs: REQUIRED");
        assertThat(field("clip_frames", "atMs").maxItems()).isEqualTo(6);
    }

    @Test
    void captionBurnRequiresWordsAndDeclaresTheStyleKeys() {
        ParamField words = field("caption_burn", "words");
        assertThat(words.kind()).isEqualTo(Kind.LIST);
        assertThat(words.required()).isTrue();
        assertThat(words.fields()).extracting(ParamField::key).containsExactly("start", "end", "word", "lineBreak");
        assertThat(words.fields()).allMatch(f -> f.kind() == Kind.JSON && !f.required());
        accepts("caption_burn", "{\"words\":[{\"start\":\"1\",\"end\":null,\"word\":5,\"lineBreak\":1}],"
                + "\"style\":{\"bold\":0,\"fontFamily\":\"\",\"fontSizePct\":null}}");
        assertThat(field("caption_burn", "startOffset").defaultValue()).isEqualTo(0);
        ParamField style = field("caption_burn", "style");
        assertThat(style.kind()).isEqualTo(Kind.OBJECT);
        assertThat(style.closed()).isFalse();
        assertThat(inner(style, "fontFamily").choices()).hasSize(32).contains("DejaVu Sans", "Kablammo");
        assertThat(inner(style, "fontSizePct").min()).isEqualByComparingTo("1");
        assertThat(inner(style, "fontSizePct").max()).isEqualByComparingTo("20");
        assertThat(inner(style, "marginPct").max()).isEqualByComparingTo("45");
        assertThat(inner(style, "highlightMode").choices()).containsExactly("sweep", "jump", "off");
        assertThat(inner(style, "backdrop").choices())
                .containsExactly("none", "dark_soft", "dark_solid", "light_solid", "custom");
        assertThat(inner(style, "outlineWidth").choices()).containsExactly("none", "thin", "medium", "thick");
        assertThat(inner(style, "maxSyllablesPerLine").min()).isEqualByComparingTo("2");
        assertThat(inner(style, "maxSyllablesPerLine").max()).isEqualByComparingTo("8");
        assertThat(inner(style, "position").choices()).containsExactly("top", "middle", "bottom");
        assertThat(inner(style, "shadow").kind()).isEqualTo(Kind.JSON);
        refuses("caption_burn", "{\"words\":[{\"start\":0,\"end\":1,\"word\":\"a\"}],\"style\":{\"fontSizePct\":21}}",
                "style.fontSizePct: OUT_OF_RANGE (1..20)");
        refuses("caption_burn", "{\"words\":[\"a\"]}", "words[0]: WRONG_TYPE (object)");
    }

    @Test
    void cleanOverlayIsClosedWithItsFourKeysAndClosedBoxItems() {
        StepParamSchema schema = schema("clean_overlay");

        assertThat(schema.closed()).isTrue();
        assertThat(schema.fields()).extracting(ParamField::key)
                .containsExactly("region", "strength", "extractText", "customRegions", "outputInputs");
        assertThat(field("clean_overlay", "region").choices()).containsExactly("auto", "manual");
        assertThat(field("clean_overlay", "strength").min()).isEqualByComparingTo("1");
        assertThat(field("clean_overlay", "strength").max()).isEqualByComparingTo("5");
        assertThat(field("clean_overlay", "customRegions").required()).isFalse();
        assertThat(field("clean_overlay", "customRegions").closed()).isTrue();
        assertThat(field("clean_overlay", "customRegions").fields()).extracting(ParamField::key)
                .containsExactly("x", "y", "w", "h");
    }

    @Test
    void cleanOverlayRefusesWhatItsReaderRefusesWithIndexedPaths() {
        refuses("clean_overlay", "{\"strength\":3,\"legacyKey\":1}", "legacyKey: UNKNOWN_KEY");
        refuses("clean_overlay",
                "{\"region\":\"manual\",\"customRegions\":[{\"x\":0.1,\"y\":0.1,\"w\":0.2}]}",
                "customRegions[0].h: REQUIRED");
        refuses("clean_overlay", "{\"customRegions\":[\"a\"]}", "customRegions[0]: WRONG_TYPE (object)");
        refuses("clean_overlay", "{\"customRegions\":[{\"x\":2,\"y\":0,\"w\":0,\"h\":0}]}",
                "customRegions[0].x: OUT_OF_RANGE (0..1)");
        refuses("clean_overlay", "{\"customRegions\":[{\"x\":0,\"y\":0,\"w\":0,\"h\":0,\"z\":1}]}",
                "customRegions[0].z: UNKNOWN_KEY");
        accepts("clean_overlay", "{\"region\":\"manual\",\"strength\":5,\"extractText\":true,"
                + "\"customRegions\":[{\"x\":0,\"y\":0.5,\"w\":1,\"h\":0.25}],\"outputInputs\":[" + ENTRY + "]}");
    }

    @Test
    void theProviderTypesAreOpenAndRequireNothing() {
        for (String type : List.of("generate_script", "generate_storyboard", "generate_speech", "generate_keyframe",
                "generate_video", "lipsync_video")) {
            assertThat(schema(type).declared()).as(type).isTrue();
            assertThat(schema(type).closed()).as(type).isFalse();
            assertThat(schema(type).fields()).as(type).allMatch(f -> !f.required());
            assertThat(field(type, "profile").kind()).isEqualTo(Kind.TEXT);
            assertThat(field(type, "payloadFields").kind()).isEqualTo(Kind.MAP);
            assertThat(field(type, "payloadDefaults").kind()).isEqualTo(Kind.OBJECT);
            assertThat(field(type, "promptSuffix").kind()).isEqualTo(Kind.TEXT);
            assertThat(field(type, "promptInstruction").kind()).isEqualTo(Kind.TEXT);
            accepts(type, "{\"profile\":\"x\",\"payloadFields\":{\"a\":\"b\"},\"legacy\":1}");
        }
    }

    @Test
    void onlyTheTypesThatBindRunInputsDeclareTheReferenceImageKeys() {
        for (String type : List.of("generate_script", "generate_storyboard", "generate_keyframe", "generate_video")) {
            assertThat(field(type, "referenceImages").kind()).as(type).isEqualTo(Kind.JSON);
            assertThat(field(type, "referenceImage").kind()).as(type).isEqualTo(Kind.TEXT);
        }
        for (String type : List.of("generate_speech", "lipsync_video")) {
            assertThat(schema(type).fields()).extracting(ParamField::key)
                    .as(type).doesNotContain("referenceImages", "referenceImage");
        }
    }
}

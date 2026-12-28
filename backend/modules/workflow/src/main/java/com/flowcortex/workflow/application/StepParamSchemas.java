package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaJob;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The params schema of every step type, each derived field by field from the code that reads the
 * config: the type's Java rule, or the Python handler for a media type ({@link MediaStepParamSchemas}). A schema is
 * closed only where that reader refuses unknown keys ({@code image.gen}, {@code clean_overlay}, the types of the
 * original seven and those of {@link WorkStepParamSchemas});
 * every other schema is open, so a config with a key it does not list still saves. A type with no
 * entry (an unknown type) reads {@link StepParamSchema#undeclared()}. A new type adds one entry here with its
 * executor, and one agreement test beside {@code StepParamSchemasTest}.
 *
 * <p>The schemas publish the contract; the type's rule keeps the cross-field and format checks a schema cannot say
 * (exactly one of {@code folderId} and {@code folderFromInput}, an https connector URL, a header value limit) and
 * runs first, so the schema of a type that has a Java rule refuses nothing the rule does not. A table that declares a pin key,
 * a choice without choices, a bound with min above max or a default outside its own limits stops the backend at
 * startup naming the type.
 */
final class StepParamSchemas {

    private static final Map<String, StepParamSchema> TABLE = table();

    private StepParamSchemas() {
    }

    /** The schema of {@code type}; undeclared for a type with no entry or a {@code null} type. */
    static StepParamSchema schemaOf(String type) {
        StepParamSchema schema = type == null ? null : TABLE.get(type);
        return schema == null ? StepParamSchema.undeclared() : schema;
    }

    /** The types with a declared schema, in table order. */
    static List<String> declaredTypes() {
        return List.copyOf(TABLE.keySet());
    }

    private static Map<String, StepParamSchema> table() {
        Map<String, StepParamSchema> table = new LinkedHashMap<>();
        declare(table, "workflow.call", StepParamSchemas::workflowCall);
        declare(table, "connector.call", StepParamSchemas::connectorCall);
        declare(table, "drive.read", StepParamSchemas::driveRead);
        declare(table, IterateStepConfig.TYPE, StepParamSchemas::iterate);
        declare(table, FetchVideoConfig.TYPE, StepParamSchemas::fetchVideo);
        declare(table, HumanSteps.QA_REVIEW, StepParamSchemas::qaReview);
        declare(table, LlmTextStepExecutor.TYPE, StepParamSchemas::llmText);
        declare(table, ImageGenStepExecutor.TYPE, StepParamSchemas::imageGen);
        WorkStepParamSchemas.all().forEach((type, schema) -> declare(table, type, schema));
        for (String type : List.of("echo", "fail", "translate", "tts", "ingest_video", "ingest_image",
                "load_template", HumanSteps.APPROVAL_CHECKPOINT, EvaluateCvStepExecutor.TYPE,
                RecommendJobsStepExecutor.TYPE)) {
            declare(table, type, StepParamSchema::open);
        }
        for (String type : List.of("generate_script", "generate_storyboard", "generate_keyframe", "generate_video")) {
            declare(table, type, () -> provider(true));
        }
        for (String type : List.of("generate_speech", "lipsync_video")) {
            declare(table, type, () -> provider(false));
        }
        declareMedia(table);
        return Collections.unmodifiableMap(table);
    }

    private static void declareMedia(Map<String, StepParamSchema> table) {
        declare(table, "probe", MediaStepParamSchemas::probe);
        declare(table, "extract_audio", MediaStepParamSchemas::filesOnly);
        declare(table, "align_audio", MediaStepParamSchemas::alignAudio);
        declare(table, "render_video", MediaStepParamSchemas::renderVideo);
        declare(table, "separate_audio", MediaStepParamSchemas::separateAudio);
        declare(table, "compose_dub", MediaStepParamSchemas::composeDub);
        declare(table, "transcribe", MediaStepParamSchemas::transcribe);
        declare(table, "compose_sales_dub", MediaStepParamSchemas::composeSalesDub);
        declare(table, "inspect", MediaStepParamSchemas::inspect);
        declare(table, "contact_sheet", MediaStepParamSchemas::contactSheet);
        declare(table, "detect_shots", MediaStepParamSchemas::detectShots);
        declare(table, "still", MediaStepParamSchemas::still);
        declare(table, "flip", MediaStepParamSchemas::filesOnly);
        declare(table, "reframe", MediaStepParamSchemas::reframe);
        declare(table, "derive", MediaStepParamSchemas::derive);
        declare(table, "grade_match", MediaStepParamSchemas::gradeMatch);
        declare(table, "concat_video", MediaStepParamSchemas::concatVideo);
        declare(table, "timeline_audio", MediaStepParamSchemas::timelineAudio);
        declare(table, "hear_speech", MediaStepParamSchemas::hearSpeech);
        declare(table, "clip_frames", MediaStepParamSchemas::clipFrames);
        declare(table, "caption_burn", MediaStepParamSchemas::captionBurn);
        declare(table, "clean_overlay", MediaStepParamSchemas::cleanOverlay);
    }

    /**
     * {@code ProviderStepExecutor}: free-form, nothing required (the profile has the executor's own default and every
     * other check compares two keys). {@code referenceImages} (the string {@code all} or a list of 1 to 3 input keys)
     * and {@code referenceImage} are read only by the types that bind run inputs.
     */
    private static StepParamSchema provider(boolean bindsRunInputs) {
        List<ParamField> fields = new ArrayList<>(List.of(
                ParamField.text("profile"),
                ParamField.map("payloadFields"),
                ParamField.object("payloadDefaults", false),
                ParamField.text("promptSuffix"),
                ParamField.text("promptInstruction")));
        if (bindsRunInputs) {
            fields.add(ParamField.json("referenceImages"));
            fields.add(ParamField.text("referenceImage"));
        }
        return new StepParamSchema(true, false, fields);
    }

    /**
     * {@code ImageGenConfig}: closed, every key but {@code model}, which is the step's pin. {@code model} is required by
     * the rule, so the step-types entry says {@code pin.required}. The choices of {@code aspectRatio},
     * {@code outputFormat}, {@code style} and {@code magicPrompt}, the cap of {@code numImages} and a prompt cap below
     * 8000 depend on the chosen model, so they stay with the rule and only the kind is published.
     */
    private static StepParamSchema imageGen() {
        return StepParamSchema.closed(
                ParamField.text("prompt").withMaxLength(ImageGenConfig.PROMPT_CEILING),
                ParamField.integer("numImages").atLeast(1),
                ParamField.text("aspectRatio"),
                ParamField.text("outputFormat"),
                ParamField.integer("seed").between(0, ImageGenConfig.MAX_SEED),
                ParamField.text("style"),
                ParamField.text("magicPrompt"),
                ParamField.text("negativePrompt").withMaxLength(ImageGenConfig.NEGATIVE_PROMPT_LENGTH),
                ParamField.integer("imageWeight").between(1, 100),
                MediaStepParamSchemas.outputInputs());
    }

    private static void declare(Map<String, StepParamSchema> table, String type, Supplier<StepParamSchema> schema) {
        try {
            if (table.put(type, schema.get()) != null) {
                throw new IllegalStateException("two params schemas for step type '" + type + "'");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("invalid params schema for step type '" + type + "': " + e.getMessage(), e);
        }
    }

    /** {@code WorkflowCallConfig}: only {@code workflowId}, a UUID string. */
    private static StepParamSchema workflowCall() {
        return StepParamSchema.closed(ParamField.text("workflowId").asRequired().withMaxLength(36));
    }

    /** {@code ConnectorCallConfig}; its limits on a header value, the credential names and the body are the rule's. */
    private static StepParamSchema connectorCall() {
        return StepParamSchema.closed(
                ParamField.text("connector").asRequired(),
                ParamField.choice("method", List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")),
                ParamField.text("url").asRequired().withMaxLength(2048),
                ParamField.map("headers").withMaxItems(10),
                ParamField.json("body"),
                ParamField.bool("bodyFromInput"));
    }

    /** {@code DriveReadConfig}: nothing is required, because "exactly one source" is the rule's cross-field check. */
    private static StepParamSchema driveRead() {
        return StepParamSchema.closed(
                ParamField.text("folderId"),
                ParamField.bool("folderFromInput"),
                ParamField.integer("maxFiles").between(1, DriveReadConfig.MAX_FILES)
                        .withDefault(DriveReadConfig.DEFAULT_MAX_FILES));
    }

    /**
     * {@link IterateStepConfig}. The child type choices are the closed list; the type's rule checks the narrower set
     * the registry has registered first, so this superset never refuses on its own.
     */
    private static StepParamSchema iterate() {
        return StepParamSchema.closed(
                ParamField.object("child", true,
                        ParamField.choice("type", List.copyOf(new TreeSet<>(IterateStepConfig.CHILD_TYPES)))
                                .asRequired(),
                        ParamField.object("config", false)).asRequired(),
                ParamField.integer("maxItems").between(1, 50).withDefault(50),
                ParamField.integer("concurrency").between(1, 10).withDefault(3),
                ParamField.choice("onItemError", List.of("continue", "fail")).withDefault("continue"));
    }

    /** {@code FetchVideoConfig}; the link format (http or https, a host, no user info) stays with the rule. */
    private static StepParamSchema fetchVideo() {
        return StepParamSchema.closed(
                ParamField.text("url").withMaxLength(MediaJob.MAX_FETCH_URL_LENGTH),
                ParamField.choice("quality", List.of("best", "1080p", "720p", "audio_only")).withDefault("best"),
                ParamField.bool("extractAudio").withDefault(true));
    }

    /** The {@code qa.review} rule in {@link KnownStepTypes}: only {@code instruction}, text counted in code points. */
    private static StepParamSchema qaReview() {
        return StepParamSchema.closed(ParamField.text("instruction").withMaxLength(2000));
    }

    private static StepParamSchema llmText() {
        return StepParamSchema.closed(
                ParamField.text("prompt").withMaxLength(LlmTextConfig.MAX_PROMPT_LENGTH),
                ParamField.text("systemInstruction").withMaxLength(LlmTextConfig.MAX_SYSTEM_INSTRUCTION_LENGTH),
                ParamField.choice("outputFormat", List.of("text", "json")).withDefault("text"),
                ParamField.json("responseSchema"),
                new ParamField("temperature", ParamField.Kind.NUMBER, false, null, null, null, null, null, null,
                        null, List.of()).between(0, 2).withDefault(LlmTextConfig.DEFAULT_TEMPERATURE),
                ParamField.integer("maxOutputTokens").between(1, LlmTextConfig.MAX_OUTPUT_TOKENS)
                        .withDefault(LlmTextConfig.DEFAULT_MAX_OUTPUT_TOKENS));
    }
}

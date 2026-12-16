package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaJob;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The params schema of every step type that checks its config today: six closed schemas, each derived field by field
 * from the rule that already judges the type. A type with no entry reads {@link StepParamSchema#undeclared()}: its
 * config is read free-form, so a schema inferred from its readers could refuse a config saved today. A type's own
 * change adds one entry here with its executor, and one agreement test beside {@code StepParamSchemasTest}.
 *
 * <p>The schemas publish the contract; the type's rule keeps the cross-field and format checks a schema cannot say
 * (exactly one of {@code folderId} and {@code folderFromInput}, an https connector URL, a header value limit) and
 * runs first, so for these six types the schema refuses nothing the rule does not. A table that declares a pin key,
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
        return Collections.unmodifiableMap(table);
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

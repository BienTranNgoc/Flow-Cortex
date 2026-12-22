package com.flowcortex.workflow.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowcortex.credit.api.PriceRow;
import com.flowcortex.credit.api.PriceTable;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import com.flowcortex.workflow.application.StepTypesView;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * One step type as the builder reads it. No key is ever omitted: a value that does not apply is {@code null} and a
 * list that does not apply is empty. {@code prices} is {@code null} while credits are switched off.
 */
@Schema(name = "StepType")
record StepTypeResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) String type,
        @Schema(requiredMode = RequiredMode.REQUIRED) StepParamSchemaResponse schema,
        @Schema(requiredMode = RequiredMode.REQUIRED) StepPinResponse pin,
        @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) StepPriceTableResponse prices,
        @Schema(requiredMode = RequiredMode.REQUIRED) StepFilesResponse files) {

    /**
     * The files a step of the type reads and records. A {@code null} list is "not declared", an empty one "none".
     * {@code source} is true for a remote or ingest step, whose files a file-reading op may take;
     * {@code remoteSourcesOnly} is true for the ops that take files from such steps only.
     */
    @Schema(name = "StepFiles")
    record StepFilesResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) List<StepFileSlotResponse> inputs,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) List<StepFileOutputResponse> outputs,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean source,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean remoteSourcesOnly) {
    }

    /**
     * One file input. {@code key} is the input key, or the prefix of {@code <key>_1..<key>_<max>} when
     * {@code numbered}; {@code kinds} are {@code video}, {@code audio}, {@code image} or {@code json};
     * {@code runUpload} is true when the run's upload fills the slot if no reference is given.
     */
    @Schema(name = "StepFileSlot")
    record StepFileSlotResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String key,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean numbered,
            @Schema(requiredMode = RequiredMode.REQUIRED) int min,
            @Schema(requiredMode = RequiredMode.REQUIRED) int max,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean required,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> kinds,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean runUpload) {
    }

    /** One file the type records, with its kind. */
    @Schema(name = "StepFileOutput")
    record StepFileOutputResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) String kind) {
    }

    /** The settings a type's config takes; {@code fields} is empty when the schema is not declared. */
    @Schema(name = "StepParamSchema")
    record StepParamSchemaResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean declared,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean closed,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ParamFieldResponse> fields) {
    }

    /**
     * One setting. {@code kind} is {@code text}, {@code integer}, {@code number}, {@code boolean}, {@code choice},
     * {@code list}, {@code map}, {@code object} or {@code json}. A limit that does not apply to the kind is
     * {@code null}; {@code default} is a JSON scalar the executor uses when the key is absent. {@code fields} holds
     * the keys of an {@code object}, or of each item of a {@code list} whose items are objects.
     */
    @Schema(name = "ParamField")
    record ParamFieldResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String key,
            @Schema(requiredMode = RequiredMode.REQUIRED) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean required,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) List<String> choices,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) BigDecimal min,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) BigDecimal max,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Integer maxLength,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Integer maxItems,
            @JsonProperty("default")
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "A JSON scalar, or null when none",
                    implementation = Object.class) Object defaultValue,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Boolean closed,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ParamFieldResponse> fields) {
    }

    /**
     * The models and tiers a step of the type may be pinned to. {@code required} is true when the step's config needs
     * a {@code model} (a model is a pin key, so it is never a schema field).
     */
    @Schema(name = "StepPin")
    record StepPinResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ModelOptionResponse> models,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> tiers,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean required) {
    }

    /** A model the type can run; the labels and the tier are display data an admin sets. */
    @Schema(name = "StepModelOption")
    record ModelOptionResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String modelKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) String providerKey,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String vendorLabel,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String makerLabel,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String tier) {
    }

    /**
     * What the type costs. {@code estimatorKind} is {@code rate_card}, {@code free}, {@code mc} or {@code none};
     * {@code creditsPerRun} is the whole credits a run is charged, {@code null} when no fixed price exists.
     */
    @Schema(name = "StepPriceTable")
    record StepPriceTableResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String estimatorKind,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Long creditsPerRun,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<PriceRowResponse> rows) {
    }

    /**
     * One price row. A row with a {@code null} {@code modelKey} is the type's default price; {@code charged} marks
     * the row a run is charged by.
     */
    @Schema(name = "StepPriceRow")
    record PriceRowResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String unit,
            @Schema(requiredMode = RequiredMode.REQUIRED) String providerKey,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String modelKey,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Map<String, Object> dimensions,
            @Schema(requiredMode = RequiredMode.REQUIRED) BigDecimal creditsPerUnit,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean charged) {
    }

    static StepTypeResponse from(StepTypesView.Entry entry) {
        return new StepTypeResponse(entry.type(), schemaOf(entry.schema()),
                new StepPinResponse(entry.models().stream().map(StepTypeResponse::optionOf).toList(),
                        entry.tiers(), entry.pinRequired()),
                entry.prices() == null ? null : tableOf(entry.prices()), filesOf(entry.files()));
    }

    private static StepFilesResponse filesOf(StepTypesView.Files files) {
        return new StepFilesResponse(
                files.inputs() == null ? null : files.inputs().stream().map(slot -> new StepFileSlotResponse(
                        slot.key(), slot.numbered(), slot.min(), slot.max(), slot.required(), slot.kinds(),
                        slot.runUpload())).toList(),
                files.outputs() == null ? null : files.outputs().stream()
                        .map(output -> new StepFileOutputResponse(output.name(), output.kind())).toList(),
                files.source(), files.remoteSourcesOnly());
    }

    private static StepParamSchemaResponse schemaOf(StepParamSchema schema) {
        return new StepParamSchemaResponse(schema.declared(), schema.closed(),
                schema.fields().stream().map(StepTypeResponse::fieldOf).toList());
    }

    private static ParamFieldResponse fieldOf(ParamField field) {
        return new ParamFieldResponse(field.key(), field.kind().wire(), field.required(), field.choices(),
                field.min(), field.max(), field.maxLength(), field.maxItems(), field.defaultValue(), field.closed(),
                field.fields().stream().map(StepTypeResponse::fieldOf).toList());
    }

    private static ModelOptionResponse optionOf(ModelOption option) {
        return new ModelOptionResponse(option.modelKey(), option.providerKey(), option.vendorLabel(),
                option.makerLabel(), option.tier());
    }

    private static StepPriceTableResponse tableOf(PriceTable table) {
        return new StepPriceTableResponse(table.estimatorKind(), table.creditsPerRun(),
                table.rows().stream().map(StepTypeResponse::rowOf).toList());
    }

    private static PriceRowResponse rowOf(PriceRow row) {
        return new PriceRowResponse(row.unit().wire(), row.providerKey(), row.modelKey(), row.dimensions(),
                row.creditsPerUnit(), row.charged());
    }
}

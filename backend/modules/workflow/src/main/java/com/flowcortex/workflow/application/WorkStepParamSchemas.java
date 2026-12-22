package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/** The params schemas of the steps in {@link WorkStepExecutors}: all closed, read through {@link WorkStepConfig}. */
final class WorkStepParamSchemas {

    private WorkStepParamSchemas() {
    }

    static Map<String, Supplier<StepParamSchema>> all() {
        Map<String, Supplier<StepParamSchema>> schemas = new LinkedHashMap<>();
        schemas.put(FixedTextStepExecutor.TYPE, () -> StepParamSchema.closed(
                ParamField.text("text").asRequired().withMaxLength(FixedTextStepExecutor.MAX_LENGTH)));
        schemas.put(TextValidateStepExecutor.TYPE, () -> StepParamSchema.closed(
                ParamField.integer("minLength").between(0, TextCheck.MAX_LENGTH),
                ParamField.integer("maxLength").between(1, TextCheck.MAX_LENGTH),
                ParamField.list("required", false).withMaxItems(TextCheck.MAX_WORDS),
                ParamField.list("forbidden", false).withMaxItems(TextCheck.MAX_WORDS),
                ParamField.text("pattern").withMaxLength(TextCheck.MAX_PATTERN_LENGTH)));
        schemas.put(SaveTemplateStepExecutor.TYPE, () -> StepParamSchema.closed(
                ParamField.text("key").asRequired().withMaxLength(SaveTemplateStepExecutor.MAX_KEY_LENGTH)));
        schemas.put(DataStoreSetStepExecutor.TYPE, () -> StepParamSchema.closed(
                ParamField.text("key").asRequired().withMaxLength(SaveTemplateStepExecutor.MAX_KEY_LENGTH),
                ParamField.text("text").withMaxLength(DataStoreSetStepExecutor.MAX_TEXT_LENGTH)));
        schemas.put(DocumentReadStepExecutor.TYPE, () -> StepParamSchema.closed(
                ParamField.text("sheet").withMaxLength(ExportStepExecutor.MAX_SHEET_NAME)));
        schemas.put(ExportStepExecutor.Format.XLSX.type(), () -> StepParamSchema.closed(fileName(),
                ParamField.text("sheetName").withMaxLength(ExportStepExecutor.MAX_SHEET_NAME)));
        schemas.put(ExportStepExecutor.Format.DOCX.type(), () -> StepParamSchema.closed(fileName(), title()));
        schemas.put(ExportStepExecutor.Format.PDF.type(), () -> StepParamSchema.closed(fileName(), title()));
        schemas.put(ExportStepExecutor.Format.CSV.type(), () -> StepParamSchema.closed(fileName()));
        schemas.put(TableStepExecutor.COMPUTE, TableStepConfig::computeSchema);
        schemas.put(TableStepExecutor.CHART, TableStepConfig::chartSchema);
        schemas.put(DeliveryStepExecutor.TELEGRAM, () -> StepParamSchema.closed(message(),
                ParamField.bool("attachFile").withDefault(false)));
        schemas.put(DeliveryStepExecutor.EMAIL, () -> StepParamSchema.closed(
                ParamField.text("subject").withMaxLength(EmailDeliveryChannel.MAX_SUBJECT), message()));
        schemas.put(DeliveryStepExecutor.SLACK, () -> StepParamSchema.closed(message()));
        return schemas;
    }

    private static ParamField message() {
        return ParamField.text("message").withMaxLength(DeliveryStepExecutor.MAX_MESSAGE);
    }

    private static ParamField fileName() {
        return ParamField.text("fileName").withMaxLength(ExportStepExecutor.MAX_FILE_NAME);
    }

    private static ParamField title() {
        return ParamField.text("title").withMaxLength(ExportStepExecutor.MAX_TITLE);
    }
}

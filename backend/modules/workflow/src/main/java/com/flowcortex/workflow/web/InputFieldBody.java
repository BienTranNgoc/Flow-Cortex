package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.InputField;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.util.List;

/**
 * One field of a workflow's input form, as it is written and read. A step reads its answer with
 * <code>{input:key}</code>. {@code defaultValue} is text whatever the type ({@code yes} or {@code no} for a
 * yes-or-no field); {@code maxLength} limits a text, {@code min} and {@code max} a number, {@code options} lists the
 * answers of a choice. The service checks every value, so a refusal names the field by its position.
 */
@Schema(name = "WorkflowInputField")
record InputFieldBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 40, pattern = "[a-z][a-z0-9_]{0,39}") String key,
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 120) String label,
        @Schema(nullable = true, maxLength = 300) String help,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"short_text", "long_text", "number",
                "yes_no", "choice", "date", "link", "file"}) String type,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean required,
        @Schema(nullable = true) String defaultValue,
        @Schema(nullable = true) Integer maxLength,
        @Schema(nullable = true) BigDecimal min,
        @Schema(nullable = true) BigDecimal max,
        List<String> options) {

    static InputFieldBody from(InputField field) {
        return new InputFieldBody(field.key(), field.label(), field.help(), field.type(), field.required(),
                field.defaultValue(), field.maxLength(), field.min(), field.max(), field.options());
    }

    InputField toField() {
        List<String> given = options == null ? null
                : options.stream().map(option -> option == null ? "" : option).toList();
        return new InputField(key, label, help, type, required, defaultValue, maxLength, min, max, given);
    }
}

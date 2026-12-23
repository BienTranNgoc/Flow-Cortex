package com.flowcortex.workflow.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.application.DataStoreJson;
import com.flowcortex.workflow.application.WorkflowDataStore.Change;
import com.flowcortex.workflow.application.WorkflowDataStore.Seen;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.DateTimeException;
import java.time.Instant;
import org.springframework.http.HttpStatus;

/**
 * {@code value} is any JSON, a JSON {@code null} included; {@code dataType} is left out to keep an existing entry's type
 * (a new entry is {@code json}). The controller takes the body as text and parses it here, because only the store's
 * own mapper keeps a decimal number's digits.
 */
record PutDataEntryRequest(
        @Schema(description = "Any JSON value; required unless valueText is given", implementation = Object.class)
        JsonNode value,
        @Schema(nullable = true, description = "The value written as JSON text, in place of value, for a client whose "
                + "own numbers would lose digits") String valueText,
        @Schema(nullable = true) String dataType,
        @Schema(nullable = true, description = "Whether runs started by other members may read the entry; left out to "
                + "keep the entry's mark (a new entry is not readable)") Boolean readableByRunners,
        @Schema(nullable = true, implementation = Instant.class, description = "The updatedAt the caller last saw, or "
                + "null for a key they saw no entry under; the write is refused with DATA_STORE_CONFLICT when it is no "
                + "longer so. Left out to write over any entry") Seen expectedUpdatedAt) {

    /** A 400 for anything but a JSON object holding one of {@code value} and {@code valueText} and well-typed others. */
    static PutDataEntryRequest parse(String body) {
        JsonNode root = body == null ? null : json(body);
        if (root == null || !root.isObject()) {
            throw invalid();
        }
        String valueText = text(root, "valueText");
        if (root.has("value") == (valueText != null)) {
            throw invalid();
        }
        JsonNode value = valueText == null ? root.get("value") : json(valueText);
        if (value == null || value.isMissingNode()) {
            throw invalid();
        }
        JsonNode mark = root.get("readableByRunners");
        if (mark != null && !mark.isNull() && !mark.isBoolean()) {
            throw invalid();
        }
        return new PutDataEntryRequest(value, valueText, text(root, "dataType"),
                mark == null || mark.isNull() ? null : mark.booleanValue(),
                root.has("expectedUpdatedAt") ? Seen.at(instant(text(root, "expectedUpdatedAt"))) : Seen.UNCHECKED);
    }

    Change change() {
        return new Change(value, dataType, readableByRunners);
    }

    private static JsonNode json(String source) {
        try {
            return DataStoreJson.mapper().readTree(source);
        } catch (JsonProcessingException | NumberFormatException e) {
            // Jackson lets an exponent beyond ten digits escape as a NumberFormatException, not a parse error.
            throw invalid();
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalid();
        }
        return node.textValue();
    }

    private static Instant instant(String text) {
        try {
            return text == null ? null : Instant.parse(text);
        } catch (DateTimeException e) {
            throw invalid();
        }
    }

    private static LocalizedStatusException invalid() {
        return new LocalizedStatusException(HttpStatus.BAD_REQUEST, new LocalizedMessage("workflow.dataStore.bodyInvalid"));
    }
}

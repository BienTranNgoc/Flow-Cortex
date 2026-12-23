package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.WorkflowDataStore;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** One data-store entry with its value; {@code valueText} is the same value as compact JSON text. */
record DataEntryResponse(
        String key,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Any JSON value", implementation = Object.class) JsonNode value,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The value as JSON text, with every digit "
                + "of its numbers") String valueText,
        String dataType, int sizeBytes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean readableByRunners,
        Instant createdAt, Instant updatedAt) {

    static DataEntryResponse from(WorkflowDataStore.Entry entry) {
        return new DataEntryResponse(entry.key(), DataStoreWire.toWire(entry.value()), entry.value().toString(),
                entry.dataType(), entry.sizeBytes(), entry.readableByRunners(), entry.createdAt(), entry.updatedAt());
    }
}

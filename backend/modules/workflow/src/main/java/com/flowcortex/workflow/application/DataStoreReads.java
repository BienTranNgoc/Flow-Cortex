package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.workflow.domain.WorkflowDataEntry;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import java.io.UncheckedIOException;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What a run reads from the data store of its own workflow: every entry when the workflow's owner started it, else
 * only those the owner marked readable by runners.
 */
@Component
class DataStoreReads {

    static final String KEY_NOT_FOUND = "data_store_key_not_found";

    private final WorkflowDataEntryRepository entries;

    DataStoreReads(WorkflowDataEntryRepository entries) {
        this.entries = entries;
    }

    /**
     * The entry's text when its value is a JSON string, else its value as compact JSON.
     *
     * @throws StepFailedException with {@link #KEY_NOT_FOUND}, in the same words whether the entry is absent or not
     *         marked, so a runner cannot tell the two apart
     */
    String read(UUID runId, String key) {
        return entries.findReadableByRun(runId, key).map(WorkflowDataEntry::getValue).map(DataStoreReads::text)
                .orElseThrow(() -> new StepFailedException(KEY_NOT_FOUND,
                        "The data store of this workflow has no entry '" + key + "' that this run may read."));
    }

    private static String text(String stored) {
        try {
            JsonNode value = DataStoreJson.mapper().readTree(stored);
            return value.isTextual() ? value.textValue() : DataStoreJson.mapper().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}

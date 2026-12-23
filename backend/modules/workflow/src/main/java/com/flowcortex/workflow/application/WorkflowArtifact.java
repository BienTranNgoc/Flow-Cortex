package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.InputField;
import java.time.Instant;
import java.util.List;

/**
 * A parsed workflow artifact: the name, the ordered steps and the data-store entries (empty when the file has no
 * {@code dataStore} section) and the fields of the input form (empty without one), nothing environment-bound.
 */
public record WorkflowArtifact(int formatVersion, Instant exportedAt, String name, List<StepDefinition> steps,
        List<WorkflowDataStore.Seed> dataStore, List<InputField> inputForm) {

    public WorkflowArtifact(int formatVersion, Instant exportedAt, String name, List<StepDefinition> steps,
            List<WorkflowDataStore.Seed> dataStore) {
        this(formatVersion, exportedAt, name, steps, dataStore, List.of());
    }
}

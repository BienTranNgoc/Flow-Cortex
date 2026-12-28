package com.flowcortex.workflow.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One run as other modules read it. {@code workflowName} is null when the workflow is gone;
 * {@code status} is the lowercase run status; {@code titleInput} is the text a title derives
 * from (null when the run has none); {@code inputFileName} is set only for a run started with a
 * file outside Ad Video; {@code steps} are ordered by {@code stepOrder}; {@code keptResult} marks the one
 * film run whose video goes to the library and is false for every other run.
 */
public record RunRecord(UUID runId, UUID ownerId, UUID workflowId, String workflowName, String status,
        String titleInput, String inputFileName, Instant finishedAt, List<RunRecordStep> steps,
        boolean keptResult) {

    public RunRecord {
        steps = List.copyOf(steps);
    }

    public RunRecord(UUID runId, UUID ownerId, UUID workflowId, String workflowName, String status,
            String titleInput, String inputFileName, Instant finishedAt, List<RunRecordStep> steps) {
        this(runId, ownerId, workflowId, workflowName, status, titleInput, inputFileName, finishedAt, steps, false);
    }
}

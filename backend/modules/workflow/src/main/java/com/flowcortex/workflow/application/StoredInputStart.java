package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowRunService;
import java.util.UUID;

/**
 * Starts a run from an input that was stored earlier: a batch row's or a schedule's. Stored answers of an input form
 * go to the start that checks them and any other input to the one that takes a text, so when the workflow gained or
 * lost its form since, the start is refused instead of running on the wrong kind of input.
 */
final class StoredInputStart {

    private StoredInputStart() {
    }

    static RunView start(WorkflowRunService runs, UUID ownerId, UUID workflowId, String input, boolean formInput,
            boolean acknowledgeCost, String requestKey) {
        return formInput
                ? runs.startRun(ownerId, workflowId, InputAnswers.sent(input), null, acknowledgeCost, requestKey)
                : runs.startRun(ownerId, workflowId, input, null, null, null, acknowledgeCost, requestKey);
    }
}

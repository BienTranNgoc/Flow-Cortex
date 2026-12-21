package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The steps of a workflow that a {@code workflow.call} step names, resolved as the call itself resolves its callee:
 * the workflow must be visible to the owner, and the steps are the ones that owner is served.
 */
@Component
class ClipCallTargets {

    private final WorkflowRepository workflows;
    private final ServedDefinitions served;

    ClipCallTargets(WorkflowRepository workflows, ServedDefinitions served) {
        this.workflows = workflows;
        this.served = served;
    }

    /** The callee's steps, empty when it is not visible to {@code ownerId}. */
    List<StepDef> stepsOf(UUID ownerId, UUID workflowId) {
        return workflows.findVisibleTo(workflowId, ownerId)
                .map(workflow -> RunStartGuards.defsOf(served.stepsFor(workflow, ownerId)))
                .orElse(List.of());
    }
}

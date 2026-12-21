package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** The step types that render a clip on the clip provider; the only ones the clip guard applies to. */
final class ClipSteps {

    static final Set<String> TYPES = Set.of("generate_video");

    /** How many calls deep a run may start a child: the same bound the call step enforces. */
    private static final int MAX_CALL_LEVELS = WorkflowCallRules.MAX_PARENT_DEPTH + 1;

    private ClipSteps() {
    }

    /**
     * Whether a step, the child type of an iterate step, or a workflow a {@code workflow.call} step reaches within
     * the call-depth limit is a clip step. A workflow already on the path being followed is not followed again.
     * @param callee the steps of the workflow a {@code workflow.call} step names
     */
    static boolean any(List<StepDef> steps, Function<UUID, List<StepDef>> callee) {
        return any(steps, callee, MAX_CALL_LEVELS, new HashSet<>());
    }

    private static boolean any(List<StepDef> steps, Function<UUID, List<StepDef>> callee, int levels,
            Set<UUID> followed) {
        for (StepDef step : steps) {
            if (IterateStepConfig.effectiveTypes(step.type(), step.config()).stream().anyMatch(TYPES::contains)) {
                return true;
            }
            if (levels > 0 && WorkflowCallStepExecutor.TYPE.equals(step.type())) {
                WorkflowCallConfig call = WorkflowCallConfig.parse(step.config()).config();
                if (call != null && followed.add(call.workflowId())) {
                    boolean clip = any(callee.apply(call.workflowId()), callee, levels - 1, followed);
                    followed.remove(call.workflowId());
                    if (clip) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}

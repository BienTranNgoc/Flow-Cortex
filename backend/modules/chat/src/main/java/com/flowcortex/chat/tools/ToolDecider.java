package com.flowcortex.chat.tools;

import com.flowcortex.chat.tools.ToolDecision.RefuseReason;
import java.util.List;
import java.util.Optional;

/**
 * Decides what to do with one tool call, without running anything. The order is fixed and the first match wins:
 * (1) refuse a forbidden, unknown, server-only or not-offered tool, and a tool that already had its share of
 * invalid calls; (2) fix_params when the arguments fail the tool's schema; (3) estimate_required for a SPEND tool
 * with no estimate; (4) pause for a tool that needs approval; (5) run.
 */
public final class ToolDecider {

    /** Invalid calls one tool may make in a turn; the next call to it is refused. */
    public static final int MAX_INVALID_CALLS = 2;

    private final ToolRegistry registry;
    private final SurfaceProfiles profiles;

    public ToolDecider(ToolRegistry registry, SurfaceProfiles profiles) {
        this.registry = registry;
        this.profiles = profiles;
    }

    /**
     * @param estimateAttached the call's target already has a fresh credit estimate
     * @param invalidCallsSoFar invalid calls to this tool earlier in the turn
     */
    public ToolDecision decide(ChatSurface surface, String name, String argsJson, boolean estimateAttached,
            int invalidCallsSoFar) {
        if (ToolRegistry.isForbidden(name)) {
            return new ToolDecision.Refuse(RefuseReason.FORBIDDEN);
        }
        Optional<ToolDescriptor> found = registry.find(name);
        if (found.isEmpty()) {
            return new ToolDecision.Refuse(RefuseReason.UNKNOWN);
        }
        ToolDescriptor tool = found.get();
        if (!tool.modelCallable()) {
            return new ToolDecision.Refuse(RefuseReason.SERVER_ONLY);
        }
        if (!profiles.profile(surface).tools().contains(name)) {
            return new ToolDecision.Refuse(RefuseReason.NOT_ALLOWED);
        }
        if (invalidCallsSoFar >= MAX_INVALID_CALLS) {
            return new ToolDecision.Refuse(RefuseReason.TOO_MANY_INVALID);
        }
        List<ParamValidator.Problem> problems = registry.validator(name).orElseThrow().validate(argsJson);
        if (!problems.isEmpty()) {
            return new ToolDecision.FixParams(problems);
        }
        if (tool.risk() == ToolRisk.SPEND && !estimateAttached) {
            return new ToolDecision.EstimateRequired();
        }
        return tool.needsApproval() ? new ToolDecision.Pause() : new ToolDecision.Run();
    }
}

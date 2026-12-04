package com.flowcortex.workflow.api;

import com.flowcortex.credit.api.CreditAccounts;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public view of a {@code workflow} row returned by {@link WorkflowService}.
 * {@code steps} is always populated in definition order. {@code available} is false while a step
 * type it uses is switched off; starting a run of it is then refused. {@code status} is {@code draft} or
 * {@code published}; {@code visibility} says who besides the owner can read it. {@code publishedVersionId} is the
 * version the pointer names; {@code servedVersion} is the number of the version the caller is served in place of the
 * live draft, null when {@code steps} are the live ones. {@code allowFork} is the owner's switch, {@code forkCount}
 * how many times it was forked and {@code forkedFromId} the workflow it was forked from, null when it is not a fork.
 * {@code startInput} is what a run needs from the member: {@code link} (a pasted link), {@code image} (one uploaded
 * image), {@code upload} (an uploaded file) or {@code text}. {@code generateInsight} is the owner's switch for a
 * model-written reading of a table result. {@code bookmarked} is whether the viewer saved it; only the member list,
 * the detail read and the saved list fill it, every other builder leaves it false.
 */
public record WorkflowView(
        UUID id, UUID ownerId, String name, WorkflowVisibility visibility, Instant createdAt, Instant updatedAt,
        List<WorkflowStepView> steps, boolean available, String status, UUID publishedVersionId,
        Integer servedVersion, boolean allowFork, int forkCount, UUID forkedFromId, String startInput,
        boolean generateInsight, boolean bookmarked) {

    public WorkflowView(UUID id, UUID ownerId, String name, WorkflowVisibility visibility, Instant createdAt,
            Instant updatedAt, List<WorkflowStepView> steps, boolean available, String status, UUID publishedVersionId,
            Integer servedVersion) {
        this(id, ownerId, name, visibility, createdAt, updatedAt, steps, available, status, publishedVersionId,
                servedVersion, false, 0, null, "text", false, false);
    }

    /**
     * Sum of the steps' configured costs, an iterate step counted as its {@code maxItems} child steps;
     * {@code null} while credits are switched off.
     */
    public Long estimatedCredits(CreditAccounts credits) {
        return credits.enabled() ? credits.estimate(steps.stream()
                .flatMap(step -> IterateStepConfig.effectiveTypes(step.type(), step.config()).stream()).toList())
                : null;
    }
}

package com.flowcortex.workflow.api;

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
 * the detail read and the saved list fill it, every other builder leaves it false. {@code inputFields} is the form a
 * run is started with; when it is empty {@code startInput} alone says what a run takes.
 */
public record WorkflowView(
        UUID id, UUID ownerId, String name, WorkflowVisibility visibility, Instant createdAt, Instant updatedAt,
        List<WorkflowStepView> steps, boolean available, String status, UUID publishedVersionId,
        Integer servedVersion, boolean allowFork, int forkCount, UUID forkedFromId, String startInput,
        boolean generateInsight, boolean bookmarked, Long pricedBeforeStripping, List<InputField> inputFields) {

    public WorkflowView(UUID id, UUID ownerId, String name, WorkflowVisibility visibility, Instant createdAt,
            Instant updatedAt, List<WorkflowStepView> steps, boolean available, String status, UUID publishedVersionId,
            Integer servedVersion, boolean allowFork, int forkCount, UUID forkedFromId, String startInput,
            boolean generateInsight, boolean bookmarked, Long pricedBeforeStripping) {
        this(id, ownerId, name, visibility, createdAt, updatedAt, steps, available, status, publishedVersionId,
                servedVersion, allowFork, forkCount, forkedFromId, startInput, generateInsight, bookmarked,
                pricedBeforeStripping, List.of());
    }

    /**
     * {@code pricedBeforeStripping} is the estimate computed from the full served steps for a reader who may not see
     * their config; null when {@code steps} are the full ones and are priced as they are.
     */
    public WorkflowView(UUID id, UUID ownerId, String name, WorkflowVisibility visibility, Instant createdAt,
            Instant updatedAt, List<WorkflowStepView> steps, boolean available, String status, UUID publishedVersionId,
            Integer servedVersion, boolean allowFork, int forkCount, UUID forkedFromId, String startInput,
            boolean generateInsight, boolean bookmarked) {
        this(id, ownerId, name, visibility, createdAt, updatedAt, steps, available, status, publishedVersionId,
                servedVersion, allowFork, forkCount, forkedFromId, startInput, generateInsight, bookmarked, null);
    }

    public WorkflowView(UUID id, UUID ownerId, String name, WorkflowVisibility visibility, Instant createdAt,
            Instant updatedAt, List<WorkflowStepView> steps, boolean available, String status, UUID publishedVersionId,
            Integer servedVersion) {
        this(id, ownerId, name, visibility, createdAt, updatedAt, steps, available, status, publishedVersionId,
                servedVersion, false, 0, null, "text", false, false);
    }

    /** The same view with the form of the definition its {@code steps} come from. */
    public WorkflowView withInputFields(List<InputField> fields) {
        return new WorkflowView(id, ownerId, name, visibility, createdAt, updatedAt, steps, available, status,
                publishedVersionId, servedVersion, allowFork, forkCount, forkedFromId, startInput, generateInsight,
                bookmarked, pricedBeforeStripping, fields);
    }

    /**
     * Sum of the steps' costs priced by their pins, an iterate step counted as its {@code maxItems} child steps,
     * the number the estimate endpoint totals; {@code null} while credits are switched off.
     */
    public Long estimatedCredits(WorkflowCostEstimator costs) {
        return pricedBeforeStripping != null ? pricedBeforeStripping : costs.estimatedCredits(steps);
    }
}

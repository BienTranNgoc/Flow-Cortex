package com.flowcortex.workflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One step's execution within a {@link WorkflowRun}. The status ladder is enforced in the
 * mutators — {@link #markRunning}, {@link #recordPickup}, {@link #extendLease}, {@link
 * #markCompleted}, {@link #markError} — every other call throws {@link IllegalStateException}.
 *
 * <p>The mutators model the transitions for direct testing; the live engine applies each one as
 * an atomic row-count {@code UPDATE ... WHERE status = ... AND attempt = ...} ({@code
 * RunStepRepository}) — those statements are the real guard against two executors, a late
 * result or a reaper racing the same step, not these in-memory checks.
 *
 * <p>A {@code running} step with no {@code pickedUpAt} is still waiting in the queue; once
 * picked up it is held by {@code leaseUntil} (extended by heartbeats) and {@code runDeadline}.
 */
@Entity
@Table(name = "run_step")
public class RunStep {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "step_order", nullable = false, updatable = false)
    private short stepOrder;

    @Column(name = "type", nullable = false, updatable = false)
    private String type;

    @Column(name = "status", nullable = false)
    private RunStepStatus status;

    @Column(name = "input")
    private String input;

    @Column(name = "output")
    private String output;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "progress_percent")
    private Short progressPercent;

    /** Where the provider says this step waits, as last reported by its current delivery; all null if nothing was. */
    @Column(name = "vendor_wait_phase")
    private String vendorWaitPhase;

    @Column(name = "vendor_wait_queue_position")
    private Integer vendorWaitQueuePosition;

    @Column(name = "vendor_wait_eta_min_seconds")
    private Integer vendorWaitEtaMinSeconds;

    @Column(name = "vendor_wait_eta_max_seconds")
    private Integer vendorWaitEtaMaxSeconds;

    @Column(name = "vendor_wait_reported_at")
    private Instant vendorWaitReportedAt;

    @Column(name = "attempt", nullable = false)
    private short attempt = 1;

    @Column(name = "error_code")
    private String errorCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "outputs")
    private String outputs;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "queue_deadline")
    private Instant queueDeadline;

    @Column(name = "run_deadline")
    private Instant runDeadline;

    @Column(name = "delivery_count", nullable = false)
    private short deliveryCount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config")
    private String config;

    @Column(name = "input_ref", updatable = false)
    private String inputRef;

    @Column(name = "parent_step_id", updatable = false)
    private UUID parentStepId;

    @Column(name = "parent_attempt", updatable = false)
    private Short parentAttempt;

    @Column(name = "item_index", updatable = false)
    private Short itemIndex;

    /** The first step this one does over again, the same for every later copy; {@code null} when it repeats nothing. */
    @Column(name = "origin_step_id", updatable = false)
    private UUID originStepId;

    /** The step of an earlier run this one was carried over from; {@code null} when it ran itself. */
    @Column(name = "reused_from_step_id", updatable = false)
    private UUID reusedFromStepId;

    /** Written only by {@code RunStepRepository#applyEdit}, so no entity flush can put a stale copy back. */
    @Column(name = "edited_output", updatable = false)
    private String editedOutput;

    @Column(name = "edited_at", updatable = false)
    private Instant editedAt;

    @Column(name = "edit_diff_pct", updatable = false)
    private BigDecimal editDiffPct;

    @Column(name = "edit_seq", nullable = false, updatable = false)
    private int editSeq;

    /** Required by JPA. */
    protected RunStep() {
    }

    public RunStep(UUID id, UUID runId, short stepOrder, String type) {
        this(id, runId, stepOrder, type, null);
    }

    /** A pending step whose input is fixed when its run starts rather than resolved at dispatch. */
    public RunStep(UUID id, UUID runId, short stepOrder, String type, String input) {
        this(id, runId, stepOrder, type, input, null, null);
    }

    /**
     * A pending step carrying the {@code config} and {@code inputRef} of the definition it was
     * started from; dispatch reads only these, so later edits to the workflow never reach it.
     */
    public RunStep(UUID id, UUID runId, short stepOrder, String type, String input, String config,
            String inputRef) {
        this.id = id;
        this.runId = runId;
        this.stepOrder = stepOrder;
        this.type = type;
        this.input = input;
        this.config = config;
        this.inputRef = inputRef;
        this.status = RunStepStatus.PENDING;
    }

    /**
     * A step a run retry carries over from the run it retries: {@code completed} at attempt 1 with the
     * original's input, output and stored objects (already copied), never dispatched or charged. The original's
     * current edit, if any, travels with it at {@code editSeq} 1 (0 when there is none).
     */
    public static RunStep reused(UUID id, UUID runId, short stepOrder, String type, String input, String config,
            String inputRef, String output, String outputs, Instant startedAt, Instant finishedAt,
            String editedOutput, Instant editedAt, BigDecimal editDiffPct, int editSeq) {
        RunStep step = new RunStep(id, runId, stepOrder, type, input, config, inputRef);
        step.status = RunStepStatus.COMPLETED;
        step.output = output;
        step.outputs = outputs;
        step.startedAt = startedAt;
        step.finishedAt = finishedAt;
        step.editedOutput = editedOutput;
        step.editedAt = editedAt;
        step.editDiffPct = editDiffPct;
        step.editSeq = editSeq;
        return step;
    }

    /** Names the step a {@link #reused} one copies; without it, what that step read elsewhere cannot be found. */
    public RunStep reusedFrom(UUID stepId) {
        this.reusedFromStepId = stepId;
        return this;
    }

    /**
     * A pending item of the iterate step {@code parentStepId}, in that step's {@code parentAttempt}:
     * it takes the parent's order, carries the item as its input and has no config of its own.
     */
    public static RunStep child(UUID runId, short stepOrder, String type, UUID parentStepId, short parentAttempt,
            short itemIndex, String input) {
        RunStep step = new RunStep(UUID.randomUUID(), runId, stepOrder, type, input);
        step.parentStepId = parentStepId;
        step.parentAttempt = parentAttempt;
        step.itemIndex = itemIndex;
        return step;
    }

    /**
     * An item of a retried iterate step that an earlier attempt already finished: {@code completed} at
     * attempt 1 in {@code parentAttempt} with {@code earlier}'s input, output, stored objects and timing,
     * never claimed or charged.
     */
    public static RunStep completedCopy(RunStep earlier, short parentAttempt) {
        RunStep step = child(earlier.runId, earlier.stepOrder, earlier.type, earlier.parentStepId, parentAttempt,
                earlier.itemIndex, earlier.input);
        step.status = RunStepStatus.COMPLETED;
        step.output = earlier.output;
        step.outputs = earlier.outputs;
        step.startedAt = earlier.startedAt;
        step.finishedAt = earlier.finishedAt;
        return step;
    }

    /** Marks this step, not stored yet, as {@code earlier} done over again in a new run. */
    public RunStep repeating(RunStep earlier) {
        this.originStepId = earlier.origin();
        return this;
    }

    /** The first step of the chain of copies this one belongs to; the step itself when it repeats nothing. */
    public UUID origin() {
        return originStepId == null ? id : originStepId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRunId() {
        return runId;
    }

    public short getStepOrder() {
        return stepOrder;
    }

    public String getType() {
        return type;
    }

    public RunStepStatus getStatus() {
        return status;
    }

    public String getInput() {
        return input;
    }

    /** The definition's step settings as JSON, fixed when the run started; {@code null} when it had none. */
    public String getConfig() {
        return config;
    }

    /** The definition's {@code {step:K}} input reference, fixed when the run started; {@code null} = default. */
    public String getInputRef() {
        return inputRef;
    }

    /** The iterate step this row is an item of; {@code null} for a top-level step. */
    public UUID getParentStepId() {
        return parentStepId;
    }

    /** The attempt of the parent step this item belongs to; {@code null} for a top-level step. */
    public Short getParentAttempt() {
        return parentAttempt;
    }

    /** The item's 0-based position in the parent's list; {@code null} for a top-level step. */
    public Short getItemIndex() {
        return itemIndex;
    }

    public String getOutput() {
        return output;
    }

    /** The whole output with the member's edited text applied; {@code null} when no edit is current. */
    public String getEditedOutput() {
        return editedOutput;
    }

    public Instant getEditedAt() {
        return editedAt;
    }

    /** How far the edited text is from the original, 0 to 100; {@code null} when no edit is current. */
    public BigDecimal getEditDiffPct() {
        return editDiffPct;
    }

    /** The change counter behind the revision token: raised by every edit, undo and discard that changes the step. */
    public int getEditSeq() {
        return editSeq;
    }

    /** What later steps, Drive and the run's result read: the edit when one is current, else the original. */
    public String effectiveOutput() {
        return editedOutput != null ? editedOutput : output;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public Short getProgressPercent() {
        return progressPercent;
    }

    public short getAttempt() {
        return attempt;
    }

    public String getErrorCode() {
        return errorCode;
    }

    /** The result's objects as JSON ({@code [{name, bucket, objectKey, mime, bytes, meta}]}), or {@code null}. */
    public String getOutputs() {
        return outputs;
    }

    public Instant getPickedUpAt() {
        return pickedUpAt;
    }

    public Instant getQueueDeadline() {
        return queueDeadline;
    }

    public Instant getRunDeadline() {
        return runDeadline;
    }

    public short getDeliveryCount() {
        return deliveryCount;
    }

    public String getVendorWaitPhase() {
        return vendorWaitPhase;
    }

    public Integer getVendorWaitQueuePosition() {
        return vendorWaitQueuePosition;
    }

    public Integer getVendorWaitEtaMinSeconds() {
        return vendorWaitEtaMinSeconds;
    }

    public Integer getVendorWaitEtaMaxSeconds() {
        return vendorWaitEtaMaxSeconds;
    }

    public Instant getVendorWaitReportedAt() {
        return vendorWaitReportedAt;
    }

    /** What the provider last said about the wait of this running step. */
    public void recordVendorWait(String phase, Integer queuePosition, Integer etaMinSeconds, Integer etaMaxSeconds,
            Instant reportedAt) {
        requireStatus(RunStepStatus.RUNNING, RunStepStatus.RUNNING);
        this.vendorWaitPhase = phase;
        this.vendorWaitQueuePosition = queuePosition;
        this.vendorWaitEtaMinSeconds = etaMinSeconds;
        this.vendorWaitEtaMaxSeconds = etaMaxSeconds;
        this.vendorWaitReportedAt = reportedAt;
    }

    private void clearVendorWait() {
        this.vendorWaitPhase = null;
        this.vendorWaitQueuePosition = null;
        this.vendorWaitEtaMinSeconds = null;
        this.vendorWaitEtaMaxSeconds = null;
        this.vendorWaitReportedAt = null;
    }

    /** {@code pending -> running}. */
    public void markRunning(Instant now) {
        markRunning(now, null);
    }

    /** {@code pending -> running}, waiting for pickup until {@code queueDeadline}. */
    public void markRunning(Instant now, Instant queueDeadline) {
        requireStatus(RunStepStatus.PENDING, RunStepStatus.RUNNING);
        this.status = RunStepStatus.RUNNING;
        this.startedAt = now;
        this.queueDeadline = queueDeadline;
    }

    /**
     * An executor picked the step up (once per delivery): the first pickup time is kept, the
     * run deadline restarts unless an older delivery arrives late; the lease never moves back.
     */
    public void recordPickup(Instant at, Instant leaseUntil, Instant runDeadline, short deliveryCount) {
        requireStatus(RunStepStatus.RUNNING, RunStepStatus.RUNNING);
        if (this.pickedUpAt == null) {
            this.pickedUpAt = at;
        }
        this.leaseUntil = later(this.leaseUntil, leaseUntil);
        if (deliveryCount >= this.deliveryCount) {
            this.runDeadline = runDeadline;
            this.deliveryCount = deliveryCount;
            clearVendorWait();
        }
    }

    /**
     * A heartbeat: extends the lease and records progress. A heartbeat that overtakes the
     * {@code started} message counts as pickup, and sets the run deadline only if none is set.
     */
    public void extendLease(Instant now, Instant leaseUntil, Short percent, short deliveryCount,
            Instant runDeadlineIfUnset) {
        requireStatus(RunStepStatus.RUNNING, RunStepStatus.RUNNING);
        if (percent != null && (percent < 0 || percent > 100)) {
            throw new IllegalArgumentException("progress percent must be 0..100, was " + percent);
        }
        this.leaseUntil = later(this.leaseUntil, leaseUntil);
        if (percent != null) {
            this.progressPercent = percent;
        }
        this.deliveryCount = (short) Math.max(this.deliveryCount, deliveryCount);
        if (this.pickedUpAt == null) {
            this.pickedUpAt = now;
        }
        if (this.runDeadline == null) {
            this.runDeadline = runDeadlineIfUnset;
        }
    }

    /**
     * {@code running -> completed}. {@code resolvedInput} is recorded here, not at {@link
     * #markRunning}, since it's only known once input resolution succeeds.
     */
    public void markCompleted(String resolvedInput, String output, Instant now) {
        markCompleted(resolvedInput, output, now, null);
    }

    /** {@code running -> completed} with the result's objects ({@link #getOutputs()}). */
    public void markCompleted(String resolvedInput, String output, Instant now, String outputs) {
        requireStatus(RunStepStatus.RUNNING, RunStepStatus.COMPLETED);
        this.status = RunStepStatus.COMPLETED;
        this.input = resolvedInput;
        this.output = output;
        this.outputs = outputs;
        this.finishedAt = now;
    }

    /**
     * {@code running -> error} — halts the owning run. {@code resolvedInput} may be {@code
     * null}: an unresolved/dangling {@code input_ref} fails before any input value exists.
     */
    public void markError(String resolvedInput, String errorMessage, Instant now) {
        markError(resolvedInput, null, errorMessage, now);
    }

    /** {@code running -> error} with a machine-readable {@code errorCode} (nullable for engine errors). */
    public void markError(String resolvedInput, String errorCode, String errorMessage, Instant now) {
        requireStatus(RunStepStatus.RUNNING, RunStepStatus.ERROR);
        this.status = RunStepStatus.ERROR;
        this.input = resolvedInput;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.finishedAt = now;
    }

    /** Resets a completed step (e.g. {@code generate_keyframe}) to run a new attempt with updated config/inputs. */
    public void resetForRegeneration(String updatedConfig, String updatedInput) {
        requireStatus(RunStepStatus.COMPLETED, RunStepStatus.PENDING);
        this.status = RunStepStatus.PENDING;
        this.attempt = (short) (this.attempt + 1);
        this.config = updatedConfig;
        if (updatedInput != null) {
            this.input = updatedInput;
        }
        this.output = null;
        this.outputs = null;
        this.errorCode = null;
        this.errorMessage = null;
        this.startedAt = null;
        this.finishedAt = null;
        this.pickedUpAt = null;
        this.leaseUntil = null;
        this.queueDeadline = null;
        this.runDeadline = null;
        this.progressPercent = null;
        clearVendorWait();
        this.deliveryCount = 0;
    }

    /** Resets a completed or errored step back to {@code PENDING} with a new attempt, keeping its config and input. */
    public void resetToPendingForReopen() {
        resetToPendingForReopen(null, null);
    }

    /** Resets a completed or errored step back to {@code PENDING}; a null config or input keeps the current one. */
    public void resetToPendingForReopen(String updatedConfig, String updatedInput) {
        if (this.status != RunStepStatus.COMPLETED && this.status != RunStepStatus.ERROR) {
            throw new IllegalStateException("Cannot reopen step from " + status);
        }
        this.status = RunStepStatus.PENDING;
        this.attempt = (short) (this.attempt + 1);
        if (updatedConfig != null) {
            this.config = updatedConfig;
        }
        if (updatedInput != null) {
            this.input = updatedInput;
        }
        this.output = null;
        this.outputs = null;
        this.errorCode = null;
        this.errorMessage = null;
        this.startedAt = null;
        this.finishedAt = null;
        this.pickedUpAt = null;
        this.leaseUntil = null;
        this.queueDeadline = null;
        this.runDeadline = null;
        this.progressPercent = null;
        clearVendorWait();
        this.deliveryCount = 0;
    }

    /** Updates the snapshotted input of a still-pending downstream step (e.g. after a keyframe background change). */
    public void replacePendingInput(String updatedInput) {
        requireStatus(RunStepStatus.PENDING, RunStepStatus.PENDING);
        this.input = updatedInput;
    }

    private static Instant later(Instant current, Instant candidate) {
        return current == null || candidate.isAfter(current) ? candidate : current;
    }

    private void requireStatus(RunStepStatus required, RunStepStatus target) {
        if (status != required) {
            throw new IllegalStateException(
                    "Illegal run_step transition: cannot move to " + target + " from " + status
                            + " (required " + required + ")");
        }
    }
}

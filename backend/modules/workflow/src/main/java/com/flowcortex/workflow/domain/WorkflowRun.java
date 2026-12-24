package com.flowcortex.workflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One execution of a {@link Workflow}. {@code status} is DERIVED from this
 * run's {@link RunStep}s — {@link #markCompleted}/{@link #markError} are
 * only ever called by the orchestrator (application layer), never directly
 * by a caller.
 *
 * <p>Always owner-scoped to the user who started it — never implied shared
 * by a shared workflow DEFINITION.
 */
@Entity
@DynamicUpdate
@Table(name = "workflow_run")
public class WorkflowRun {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workflow_id", nullable = false, updatable = false)
    private UUID workflowId;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "status", nullable = false)
    private RunStatus status;

    @Column(name = "input")
    private String input;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    /** The JSON options the run was started with; {@code null} for a run started before they existed. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "options", updatable = false)
    private String options;

    /** The run's answers to the workflow's input form, field key to text; {@code null} for a run without a form. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_values", updatable = false)
    private String inputValues;

    /** The member's own name for the run; {@code null} shows the workflow's name. */
    @Column(name = "title")
    private String title;

    @Column(name = "favorite", nullable = false)
    private boolean favorite;

    /** Set only by {@code WorkflowRunRepository#softDelete}; the entity never writes it. */
    @Column(name = "deleted_at", updatable = false)
    private Instant deletedAt;

    /** Trace id of the request that started the run; {@code null} for a run started before it was stored. */
    @Column(name = "trace_id", updatable = false)
    private String traceId;

    @Column(name = "request_key", updatable = false)
    private String requestKey;

    @Column(name = "parent_run_id", updatable = false)
    private UUID parentRunId;

    @Column(name = "parent_step_id", updatable = false)
    private UUID parentStepId;

    @Column(name = "parent_step_attempt", updatable = false)
    private Short parentStepAttempt;

    @Column(name = "call_depth", nullable = false, updatable = false)
    private short callDepth;

    /** When the member agreed that this run sends again what earlier runs sent before then; {@code null} for never. */
    @Column(name = "repeat_confirmed_at", updatable = false)
    private Instant repeatConfirmedAt;

    /** True for the one film run whose video goes to the owner's library; unused by every other run. */
    @Column(name = "keep_result", nullable = false, updatable = false)
    private boolean keepResult;

    @Column(name = "feedback_verdict")
    private String feedbackVerdict;

    @Column(name = "feedback_issue")
    private String feedbackIssue;

    @Column(name = "feedback_detail")
    private String feedbackDetail;

    @Column(name = "feedback_at")
    private Instant feedbackAt;

    /** The JSON insight written once after completion; the entity never writes it. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "insight", updatable = false)
    private String insight;

    /** Required by JPA. */
    protected WorkflowRun() {
    }

    public WorkflowRun(UUID id, UUID workflowId, UUID ownerId, String input, Instant startedAt) {
        this(id, workflowId, ownerId, input, null, startedAt);
    }

    public WorkflowRun(UUID id, UUID workflowId, UUID ownerId, String input, String options, Instant startedAt) {
        this(id, workflowId, ownerId, input, options, startedAt, null);
    }

    /** {@code requestKey} is unique per owner when present: it names the start request that created this run. */
    public WorkflowRun(UUID id, UUID workflowId, UUID ownerId, String input, String options, Instant startedAt,
            String requestKey) {
        this.requestKey = requestKey;
        this.id = id;
        this.workflowId = workflowId;
        this.ownerId = ownerId;
        this.input = input;
        this.options = options;
        this.status = RunStatus.RUNNING;
        this.startedAt = startedAt;
    }

    /** Gives every creation path a trace id, so a path that never passes one still stores one. */
    @PrePersist
    void ensureTraceId() {
        if (traceId == null) {
            traceId = RunTraceIds.random();
        }
    }

    /** Fixes the trace id of a run that is not stored yet; its column is never updated afterwards. */
    public WorkflowRun withTraceId(String traceId) {
        if (this.traceId != null) {
            throw new IllegalStateException("The trace id of run " + id + " is already fixed");
        }
        this.traceId = traceId;
        return this;
    }

    /** Stores the member's agreement on a run that is not stored yet; {@code null} records none. */
    public WorkflowRun withRepeatConfirmedAt(Instant confirmedAt) {
        this.repeatConfirmedAt = confirmedAt;
        return this;
    }

    /** Marks a run that is not stored yet as one whose result is kept; the column is never updated afterwards. */
    public WorkflowRun withKeepResult(boolean keep) {
        this.keepResult = keep;
        return this;
    }

    /** Gives a run that is not stored yet its form answers; the column is never updated afterwards. */
    public WorkflowRun withInputValues(String inputValues) {
        this.inputValues = inputValues;
        return this;
    }

    public String getInputValues() {
        return inputValues;
    }

    /** A run started by a step of another run, at {@code callDepth} one more than its parent's. */
    public static WorkflowRun child(UUID id, UUID workflowId, UUID ownerId, String input, String options,
            Instant startedAt, UUID parentRunId, UUID parentStepId, short parentStepAttempt, short callDepth) {
        WorkflowRun run = new WorkflowRun(id, workflowId, ownerId, input, options, startedAt);
        run.parentRunId = parentRunId;
        run.parentStepId = parentStepId;
        run.parentStepAttempt = parentStepAttempt;
        run.callDepth = callDepth;
        return run;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public UUID getParentRunId() {
        return parentRunId;
    }

    public UUID getParentStepId() {
        return parentStepId;
    }

    public Short getParentStepAttempt() {
        return parentStepAttempt;
    }

    public short getCallDepth() {
        return callDepth;
    }

    public RunStatus getStatus() {
        return status;
    }

    /** Pauses a {@code RUNNING} run for review; any other run is left as it is and {@code false} returned. */
    public boolean markWaitingApproval() {
        if (status != RunStatus.RUNNING) {
            return false;
        }
        this.status = RunStatus.WAITING_APPROVAL;
        return true;
    }

    public void resume() {
        this.status = RunStatus.RUNNING;
        this.finishedAt = null;
    }

    /** Reopens an errored run back to {@code WAITING_APPROVAL} (e.g. after {@code speech_too_long}). */
    public boolean reopenWaitingApproval() {
        if (status != RunStatus.ERROR) {
            return false;
        }
        this.status = RunStatus.WAITING_APPROVAL;
        this.errorMessage = null;
        this.finishedAt = null;
        return true;
    }

    public String getInput() {
        return input;
    }

    public String getOptions() {
        return options;
    }

    /** Stores the already normalized title; {@code null} clears it. */
    public void rename(String normalizedTitle) {
        this.title = normalizedTitle;
    }

    public void setFavorite(boolean favorite) {
        this.favorite = favorite;
    }

    public String getTitle() {
        return title;
    }

    public boolean isFavorite() {
        return favorite;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public String getTraceId() {
        return traceId;
    }

    /** Replaces the owner's verdict; the values are already validated, {@code issue} and {@code detail} may be null. */
    public void giveFeedback(String verdict, String issue, String detail, Instant at) {
        this.feedbackVerdict = verdict;
        this.feedbackIssue = issue;
        this.feedbackDetail = detail;
        this.feedbackAt = at;
    }

    /** {@code up} or {@code down}; {@code null} while the owner has given no feedback. */
    public String getFeedbackVerdict() {
        return feedbackVerdict;
    }

    public String getFeedbackIssue() {
        return feedbackIssue;
    }

    public String getFeedbackDetail() {
        return feedbackDetail;
    }

    public Instant getFeedbackAt() {
        return feedbackAt;
    }

    /** The stored insight JSON, or {@code null} when none was written. */
    public String getInsight() {
        return insight;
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

    /** Reached once every {@link RunStep} of this run is {@code COMPLETED}. */
    public void markCompleted(Instant now) {
        this.status = RunStatus.COMPLETED;
        this.finishedAt = now;
    }

    /**
     * Reached the moment any {@link RunStep} errors — halts further dispatch. Only a {@code RUNNING} or
     * {@code WAITING_APPROVAL} run moves; any other is left as it is and {@code false} returned.
     */
    public boolean markError(String errorMessage, Instant now) {
        if (status != RunStatus.RUNNING && status != RunStatus.WAITING_APPROVAL) {
            return false;
        }
        this.status = RunStatus.ERROR;
        this.errorMessage = errorMessage;
        this.finishedAt = now;
        return true;
    }
}

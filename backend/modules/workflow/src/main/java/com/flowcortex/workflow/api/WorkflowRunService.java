package com.flowcortex.workflow.api;

import com.flowcortex.shared.web.PageView;
import java.util.UUID;
import java.util.List;
import java.util.Map;

/**
 * Public API backing {@code /api/v1/workflows/{id}/runs} (start), {@code /api/v1/runs/{id}}
 * (read) and the admin lists under {@code /api/v1/admin}.
 */
public interface WorkflowRunService {

    /**
     * Starts a run: a short transaction creates the {@code WorkflowRun} ({@code running}) plus its {@code pending}
     * {@code RunStep}s, commits, and returns immediately — execution happens asynchronously after that commit, so
     * the returned {@link RunView} reflects the just-started state ({@code pending} steps), not the eventual outcome.
     * <p>When the first step processes media, the run takes the caller's upload {@code uploadId} as that step's
     * input, and keeps {@code originalName} (cleaned) as its display input; {@code input} is not used. Otherwise
     * {@code input} is the run's input and the upload is not consulted.
     * @throws ResponseStatusException 503 if {@code flowcortex.workflow.enabled} is off, or if the workflow has a
     *         remote (media) step while the media engine is disabled; nothing is created either way
     * @throws com.flowcortex.media.api.UploadRejectedException if a media first step has no upload, or the upload
     *         is missing, not the caller's, or not acceptable; nothing is created
     * @throws NotFoundException if {@code workflowId} is not visible to {@code currentUserId}
     */
    RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, String originalName);

    /** Starts a run with ordered image uploads while keeping the single-upload API compatible. */
    RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, List<UUID> uploadIds,
            String originalName);

    /**
     * {@link #startRun(UUID, UUID, String, UUID, List, String)} with the run's {@code options} and
     * {@code acknowledgeCost}: the member has confirmed the run's cost, which a {@link RunStartGuard} may require.
     * <p>The run keeps {@code options} for its steps; {@code null} means {@link RunOptions#DEFAULTS}, and a
     * {@code null} voice means the default one. The caller has checked the voice is one the steps know.
     */
    RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, List<UUID> uploadIds,
            String originalName, RunOptions options, boolean acknowledgeCost);

    /**
     * {@link #startRun(UUID, UUID, String, UUID, List, String, RunOptions, boolean)} with default options, made
     * idempotent per owner by {@code requestKey} ({@code null}: not idempotent). A key {@code currentUserId} already used returns that run
     * unchanged, before any cost guard or upload copy; two racing starts with one key create one run.
     */
    RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, List<UUID> uploadIds,
            String originalName, boolean acknowledgeCost, String requestKey);

    /**
     * Starts a run that does {@code rerunOf} over again, idempotent per owner by {@code requestKey}: a delivery step
     * of it knows what the earlier run sent, and repeats that only when the member agreed to. Exactly one of
     * {@code input} and {@code values} is given: {@code values} for a workflow with an input form, checked as below.
     */
    RunView startRerun(UUID currentUserId, UUID workflowId, String input, Map<String, Object> values,
            boolean acknowledgeCost, String requestKey, RerunOf rerunOf);

    /**
     * Starts a run of a workflow with an input form from {@code values}, one entry per answered field by its key; the
     * other overloads refuse such a workflow and this one refuses a workflow without a form, so an answer never
     * reaches a step as something else. A file is {@code {uploadId, name}}. {@code requestKey} as above.
     * @throws com.flowcortex.shared.web.UnprocessableEntityException {@code INPUT_FORM_INVALID} with one reason per
     *         refused field ({@code values.key}), or {@code INPUT_FORM_CHANGED} when the workflow has no form
     */
    RunView startRun(UUID currentUserId, UUID workflowId, Map<String, Object> values, RunOptions options,
            boolean acknowledgeCost, String requestKey);

    /** {@link #startRun(UUID, UUID, String, UUID, String)} without an upload: a workflow whose first step takes text. */
    RunView startRun(UUID currentUserId, UUID workflowId, String input);

    /** @throws NotFoundException if {@code runId} doesn't exist or isn't owned by {@code currentUserId} (always owner-scoped) */
    RunView getRun(UUID currentUserId, UUID runId);

    /**
     * A download URL for output {@code name} of step {@code stepOrder}, always owner-scoped.
     * @throws NotFoundException if the run is not {@code currentUserId}'s, or the step or the output does not exist
     */
    RunOutputUrlView getOutputUrl(UUID currentUserId, UUID runId, int stepOrder, String name);

    /**
     * The inputs the run was started with, in start order, each with a time-limited URL to the run's stored
     * copy; empty for a run without uploads. Always owner-scoped.
     * @throws NotFoundException if the run is not {@code currentUserId}'s or does not exist
     */
    List<RunInputView> getRunInputs(UUID currentUserId, UUID runId);

    /**
     * Every user's runs, newest first, for the admin console — not owner-scoped, so callers must
     * be staff-only. Each row carries the credits it was charged when credits are on, from one grouped read.
     */
    PageView<AdminRunView> listAllRuns(AdminRunFilter filter, int page, int size);

    /**
     * Any member's run with its steps, without the run's or a step's input and output.
     * @throws NotFoundException if there is no such run
     */
    AdminRunDetailView getAdminRun(UUID runId);

    /**
     * Every remote step across all runs, newest first, for the admin console — not owner-scoped.
     * {@code status} is a lowercase step status, or {@code null} for all.
     */
    PageView<MediaJobView> listRemoteSteps(int page, int size, String status);
}

package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * {@code visibility} says who besides the owner can read it: {@code public} workflows are listable to every
 * authenticated user. {@code estimatedCredits} is the sum of its steps' configured costs; {@code null} while
 * credits are switched off. While {@code available} is false, starting a run of it answers 503.
 * {@code servedVersion} is the number of the version {@code steps} come from, null when they are the live draft;
 * {@code publishedVersionId} is the pointer. {@code allowFork} is the owner's switch, {@code forkCount} how many
 * times it was forked and {@code forkedFromId} the workflow it was forked from. {@code startInput} names the start
 * form the workflow needs. {@code generateInsight} is the owner's switch for a model-written reading of a table result.
 * {@code bookmarked} is whether the viewer saved it; it is filled on the member list, the detail read and the saved
 * list, and false on every other answer. {@code inputFields} is the form a run is started with, sent as the start's
 * {@code values}; when it is empty the workflow takes what {@code startInput} names.
 */
record WorkflowResponse(
        UUID id, String name, WorkflowVisibility visibility, Instant createdAt, Instant updatedAt,
        List<WorkflowStepResponse> steps, @Schema(nullable = true) Long estimatedCredits,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean available,
        @Schema(allowableValues = {"draft", "published"}) String status,
        @Schema(nullable = true) UUID publishedVersionId, @Schema(nullable = true) Integer servedVersion,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean allowFork,
        @Schema(requiredMode = RequiredMode.REQUIRED) int forkCount, @Schema(nullable = true) UUID forkedFromId,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"link", "image", "document", "upload", "text"})
        String startInput,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean generateInsight,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean owned,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean bookmarked,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<InputFieldBody> inputFields) {

    /** {@code owned} is true only when {@code viewerId} is the workflow owner; an admin is no exception. */
    static WorkflowResponse from(WorkflowView view, WorkflowCostEstimator costs, UUID viewerId) {
        return new WorkflowResponse(view.id(), view.name(), view.visibility(), view.createdAt(), view.updatedAt(),
                view.steps().stream().map(WorkflowStepResponse::from).toList(),
                view.estimatedCredits(costs), view.available(), view.status(), view.publishedVersionId(),
                view.servedVersion(), view.allowFork(), view.forkCount(), view.forkedFromId(), view.startInput(),
                view.generateInsight(), view.ownerId().equals(viewerId), view.bookmarked(),
                view.inputFields().stream().map(InputFieldBody::from).toList());
    }
}

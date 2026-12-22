package com.flowcortex.workflow.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Public API backing the read side of {@code /api/v1/workflows}. Every method applies the same visibility rule: a
 * workflow is visible when {@code ownerId = currentUserId}, or it is published and public, or published and unlisted
 * with a link grant for the caller — otherwise 404 ("not found", not "forbidden").
 */
public interface WorkflowService {

    List<WorkflowView> listVisibleWorkflows(UUID currentUserId);

    /** The same visible set as {@link #listVisibleWorkflows}, shaped for the chat assistant's catalog lookup. */
    List<ChatWorkflowView> listChatCatalog(UUID userId);

    /** @throws NotFoundException if {@code workflowId} is not visible to {@code currentUserId} */
    WorkflowView getVisibleWorkflow(UUID currentUserId, UUID workflowId);

    /**
     * Creates a workflow definition with its ordered steps ({@code step_order} 1-based by list position). Not
     * exposed over HTTP (fixed-demo MVP) — seeder-only, like {@link com.flowcortex.user.api.UserService#createInitialAdmin}.
     * @throws jakarta.validation.ConstraintViolationException if a step names a type the engine cannot run, one
     *         violation per such step at {@code steps[i].type}; nothing is saved
     */
    WorkflowView createWorkflow(UUID ownerId, String name, boolean shared, List<NewWorkflowStep> steps);

    /** Creates an empty private draft owned by {@code ownerId}. */
    WorkflowView createDraft(UUID ownerId, String name);

    /**
     * Changes a workflow the caller owns: 403 when the caller can see it but does not own it, 404 when it is
     * unknown, deleted or hidden from the caller.
     */
    WorkflowView updateWorkflow(UUID callerId, UUID workflowId, UpdateWorkflow update);

    /**
     * Replaces the input form of a workflow the caller owns; an empty list removes it. 422 with one reason per field
     * that is not sound, and while a step reads a field the new form no longer holds as text; other refusals as for
     * {@link #updateWorkflow}. Members served a version keep that version's form until a new one is published.
     */
    WorkflowView setInputForm(UUID callerId, UUID workflowId, List<InputField> fields);

    /** Checks {@code values} against {@code fields} without starting anything. */
    CheckedAnswers checkAnswers(List<InputField> fields, Map<String, Object> values);

    /** Soft-deletes a workflow the caller owns; refusals as for {@link #updateWorkflow}. */
    void deleteWorkflow(UUID callerId, UUID workflowId);

    /** Appends a step at the next position; refusals as for {@link #updateWorkflow}, plus 400 and 422 on the step. */
    WorkflowStepView addStep(UUID callerId, UUID workflowId, NewStep step);

    /** Edits name, config and input reference of a step of the workflow; the type and position never change. */
    WorkflowStepView updateStep(UUID callerId, UUID workflowId, UUID stepId, StepEdit edit);

    /**
     * Removes a step and closes the gap: later steps move down one and every explicit reference keeps reading the
     * step it read. Refused with 409 while another step reads the deleted one; other refusals as for
     * {@link #updateWorkflow}, plus 404 for a step of another workflow and 400 when the result is not a valid
     * definition.
     */
    void deleteStep(UUID callerId, UUID workflowId, UUID stepId);

    /**
     * Puts the steps in the order of {@code stepIds}, which must list every step exactly once: 422 on a repeated id,
     * 409 on a missing or foreign one, 422 when a step would read a step at or after itself. References move with
     * their steps. Refusals as for {@link #deleteStep}.
     */
    WorkflowView reorderSteps(UUID callerId, UUID workflowId, List<UUID> stepIds);
}

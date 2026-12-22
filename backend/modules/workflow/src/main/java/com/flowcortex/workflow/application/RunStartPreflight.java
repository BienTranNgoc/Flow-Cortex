package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.application.ServedDefinitions.ServedSteps;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The checks a run start applies before it creates anything, in the order it applies them, split where the
 * request-key lookup sits: {@link #resolve} before it and {@link #checkSteps} after it. A batch applies both
 * once at creation, so what a run start refuses a batch refuses too.
 */
@Component
class RunStartPreflight {

    private final WorkflowRepository workflowRepository;
    private final ServedDefinitions servedDefinitions;
    private final StepExecutorRegistry registry;
    private final MediaJobs mediaJobs;
    private final RunStartGuards runStartGuards;
    private final boolean workflowEnabled;

    @Autowired
    RunStartPreflight(WorkflowRepository workflowRepository, ServedDefinitions servedDefinitions,
            StepExecutorRegistry registry, MediaJobs mediaJobs, RunStartGuards runStartGuards,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled) {
        this.workflowRepository = workflowRepository;
        this.servedDefinitions = servedDefinitions;
        this.registry = registry;
        this.mediaJobs = mediaJobs;
        this.runStartGuards = runStartGuards;
        this.workflowEnabled = workflowEnabled;
    }

    /**
     * The workflow the caller may run.
     * @throws LocalizedStatusException 503 when workflow execution is switched off, 400 for the Ad Video workflow
     * @throws NotFoundException when the workflow is unknown or not visible to {@code ownerId}
     */
    Workflow resolve(UUID ownerId, UUID workflowId) {
        // Kill switch — checked BEFORE anything is persisted: off means no
        // run is created at all, not a run that is immediately refused.
        if (!workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.disabled"));
        }
        if (AdVideoWorkflow.isAdVideo(workflowId)) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.adVideo.startElsewhere"));
        }
        return workflowRepository.findVisibleTo(workflowId, ownerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId)));
    }

    /** The input form a run of {@code workflow} is started with; empty for a workflow without one. */
    List<InputField> inputFields(UUID ownerId, Workflow workflow) {
        return servedDefinitions.inputFieldsFor(workflow, ownerId);
    }

    /** The steps and the input form a run of {@code workflow} starts from, read once. */
    ServedSteps served(UUID ownerId, Workflow workflow) {
        return servedDefinitions.served(workflow, ownerId);
    }

    /**
     * The steps of {@code served}, once the media and dub availability and every start guard have passed.
     * @throws LocalizedStatusException 503 when a remote step needs the media engine while it is off
     * @throws LocalizedStatusException the refusal of the first step type, an iterate step's children included,
     *     that may not run now
     */
    List<WorkflowStep> checkSteps(UUID ownerId, Workflow workflow, ServedSteps served, boolean acknowledgeCost) {
        return checkSteps(ownerId, workflow, served, acknowledgeCost, ClipClaimMode.CLAIM);
    }

    /**
     * {@link #checkSteps} for a check that creates no run (a batch's creation or resume): the daily clip allowance is
     * checked, never claimed, so no place is held for a run that never links.
     */
    List<WorkflowStep> checkStepsWithoutClaim(UUID ownerId, Workflow workflow, boolean acknowledgeCost) {
        return checkSteps(ownerId, workflow, served(ownerId, workflow), acknowledgeCost, ClipClaimMode.CHECK_ONLY);
    }

    private List<WorkflowStep> checkSteps(UUID ownerId, Workflow workflow, ServedSteps served,
            boolean acknowledgeCost, ClipClaimMode claimMode) {
        List<WorkflowStep> stepDefs = served.steps();
        // Refused up front: a run whose remote step would only fail media_disabled later.
        if (stepDefs.stream().anyMatch(step -> registry.isRemote(step.getType())) && !mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
        Optional<StepExecutor> unavailable = registry.firstUnavailable(stepDefs.stream()
                .flatMap(step -> IterateStepConfig.effectiveTypes(step.getType(), step.getConfig()).stream())
                .toList());
        if (unavailable.isPresent()) {
            throw unavailable.get().unavailableRefusal();
        }
        InputFormSteps.check(served.inputFields(), RunStartGuards.defsOf(stepDefs),
                registry::snapshotsRunInputs);
        claimMode.around(
                () -> runStartGuards.check(ownerId, workflow.getId(), stepDefs, new StartContext(acknowledgeCost)));
        return stepDefs;
    }
}

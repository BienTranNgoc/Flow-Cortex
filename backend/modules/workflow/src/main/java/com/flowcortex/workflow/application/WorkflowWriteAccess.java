package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The one arbiter every workflow write passes: the row-locking load with the owner and visibility rule, and the
 * rule a step list must meet before it is stored. Callers must already run inside a transaction.
 */
@Component
class WorkflowWriteAccess {

    private final WorkflowRepository workflowRepository;
    private final StepExecutorRegistry registry;
    private final Validator validator;
    private final ModelCatalog modelCatalog;
    private final MessageSource messages;
    private final CapabilityModels capabilityModels;

    /** Without a model read: no capability has a runnable model, so {@link #requirePins} refuses every pin. */
    WorkflowWriteAccess(WorkflowRepository workflowRepository, StepExecutorRegistry registry, Validator validator,
            ModelCatalog modelCatalog, MessageSource messages) {
        this(workflowRepository, registry, validator, modelCatalog, messages, capabilities -> Map.of());
    }

    @Autowired
    WorkflowWriteAccess(WorkflowRepository workflowRepository, StepExecutorRegistry registry, Validator validator,
            ModelCatalog modelCatalog, MessageSource messages, CapabilityModels capabilityModels) {
        this.workflowRepository = workflowRepository;
        this.registry = registry;
        this.validator = validator;
        this.modelCatalog = modelCatalog;
        this.messages = messages;
        this.capabilityModels = capabilityModels;
    }

    /**
     * Loads under the row lock, then applies the owner and visibility rule (skipped for an admin), then refuses the
     * fixed Ad Video and composed video workflows, which nobody edits.
     */
    Workflow lockForWrite(Caller caller, UUID workflowId) {
        Workflow workflow = workflowRepository.findByIdAndDeletedAtIsNull(workflowId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId)));
        requireOwnerOrAdmin(caller, workflow);
        if (AdVideoWorkflow.isAdVideo(workflow.getId()) || ComposedVideoWorkflow.ID.equals(workflow.getId())) {
            throw new ConflictException(new LocalizedMessage("workflow.system.readOnly"));
        }
        return workflow;
    }

    /** The owner and visibility rule of {@link #lockForWrite} for a read, without the row lock. */
    Workflow loadForOwnerRead(Caller caller, UUID workflowId) {
        Workflow workflow = workflowRepository.findActiveById(workflowId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId)));
        requireOwnerOrAdmin(caller, workflow);
        return workflow;
    }

    /**
     * The same 404/403 rule as {@link #lockForWrite} for a read: no row lock, and the fixed Ad Video workflow
     * stays readable.
     */
    Workflow requireOwned(Caller caller, UUID workflowId) {
        Workflow workflow = (caller.admin()
                ? workflowRepository.findById(workflowId).filter(found -> found.getDeletedAt() == null)
                : workflowRepository.findVisibleTo(workflowId, caller.userId()))
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId)));
        if (!caller.admin() && !workflow.getOwnerId().equals(caller.userId())) {
            throw new LocalizedStatusException(HttpStatus.FORBIDDEN, new LocalizedMessage("workflow.notOwner"));
        }
        return workflow;
    }

    /** 404 for a caller who cannot see the workflow, 403 for one who can but does not own it. */
    private void requireOwnerOrAdmin(Caller caller, Workflow workflow) {
        if (caller.admin() || workflow.getOwnerId().equals(caller.userId())) {
            return;
        }
        if (workflowRepository.findVisibleTo(workflow.getId(), caller.userId()).isEmpty()) {
            throw new NotFoundException(new LocalizedMessage("workflow.notFound", workflow.getId()));
        }
        throw new LocalizedStatusException(HttpStatus.FORBIDDEN, new LocalizedMessage("workflow.notOwner"));
    }

    /**
     * @throws ConstraintViolationException one violation per step the engine cannot run, or that runs a capability
     *     the catalog has switched off, at {@code steps[i]}
     */
    void validateDefinition(List<NewWorkflowStep> steps) {
        Set<ConstraintViolation<KnownStepTypes.Definition>> violations =
                validator.validate(new KnownStepTypes.Definition(steps, registry.knownTypes(),
                        registry.storedInputTypes(), registry.remoteTypes(), registry.ingestTypes(),
                        registry.iterateChildTypes(), StepFileOutputs.all(), registry.outputInputTypes(),
                        switchedOff(steps)));
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
    }

    /**
     * Judges the model pins the writes introduce or change ({@link StepPins}). Reads the runnable models once for
     * the distinct types being judged, and not at all when no write holds a changed pin.
     *
     * @throws ConstraintViolationException one violation per refused pin, at {@code steps[i].config}
     */
    void requirePins(List<StepPins.PinnedWrite> writes) {
        List<StepPins.PinnedWrite> judged = writes.stream()
                .filter(write -> StepPins.judges(write.storedConfig(), write.sentConfig()))
                .toList();
        if (judged.isEmpty()) {
            return;
        }
        Set<String> types = judged.stream().map(StepPins.PinnedWrite::type).collect(Collectors.toSet());
        Set<ConstraintViolation<StepPins.Check>> violations =
                validator.validate(new StepPins.Check(judged, capabilityModels.runnable(types)));
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
    }

    /**
     * Each type among the steps' effective types that the catalog reads as off, with its refusal text at the request
     * locale. Empty while the snapshot is not loaded: the save gate fails open.
     */
    private Map<String, String> switchedOff(List<NewWorkflowStep> steps) {
        Locale locale = LocaleContextHolder.getLocale();
        Map<String, String> off = new LinkedHashMap<>();
        steps.stream()
                .flatMap(step -> IterateStepConfig.effectiveTypes(step.type(), step.config()).stream())
                .distinct()
                .filter(type -> modelCatalog.capabilityState(type) == CapabilityState.OFF)
                .forEach(type -> off.put(type,
                        messages.getMessage("workflow.catalog.switchedOff.save", new Object[] {type}, locale)));
        return off;
    }

    static List<NewWorkflowStep> definitionOf(List<WorkflowStep> steps) {
        return steps.stream()
                .map(step -> new NewWorkflowStep(step.getName(), step.getType(), step.getInputRef(), step.getConfig()))
                .toList();
    }
}

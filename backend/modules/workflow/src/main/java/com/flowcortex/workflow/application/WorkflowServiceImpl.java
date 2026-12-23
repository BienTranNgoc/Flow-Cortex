package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.ChatWorkflowView;
import com.flowcortex.workflow.api.CheckedAnswers;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.InvalidStepPositionException;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.StepEdit;
import com.flowcortex.workflow.api.UpdateWorkflow;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.WorkflowStepView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStatus;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowBookmarkRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Implementation of {@link WorkflowService}. */
@Service
class WorkflowServiceImpl implements WorkflowService, WorkflowAuthoring {

    /** Longest serialized step config accepted, in characters. */
    static final int MAX_CONFIG_CHARS = 50_000;

    private static final String ORDER_INVALID = "WORKFLOW_STEP_ORDER_INVALID";
    private static final String REFERENCE_INVALID = "WORKFLOW_STEP_REFERENCE_INVALID";
    private static final String INPUT_FORM_DEFINITION_INVALID = "INPUT_FORM_DEFINITION_INVALID";

    private static final ObjectMapper CONFIG_READER =
            new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final WorkflowTrash trash;
    private final WorkflowRepository workflowRepository;
    private final WorkflowStepRepository workflowStepRepository;
    private final StepExecutorRegistry registry;
    private final WorkflowWriteAccess writeAccess;
    private final VersionWriter versionWriter;
    private final ServedDefinitions servedDefinitions;
    private final WorkflowCostEstimator costs;
    private final WorkflowBookmarkRepository bookmarks;

    WorkflowServiceImpl(WorkflowTrash trash, WorkflowRepository workflowRepository,
            WorkflowStepRepository workflowStepRepository, StepExecutorRegistry registry,
            WorkflowWriteAccess writeAccess, VersionWriter versionWriter, ServedDefinitions servedDefinitions,
            WorkflowCostEstimator costs, WorkflowBookmarkRepository bookmarks) {
        this.trash = trash;
        this.costs = costs;
        this.bookmarks = bookmarks;
        this.workflowRepository = workflowRepository;
        this.workflowStepRepository = workflowStepRepository;
        this.registry = registry;
        this.writeAccess = writeAccess;
        this.versionWriter = versionWriter;
        this.servedDefinitions = servedDefinitions;
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowView> listVisibleWorkflows(UUID currentUserId) {
        return toViews(workflowRepository.findAllVisibleTo(currentUserId), currentUserId);
    }

    /** The one mapping of workflows to the views a member list shows, in the given order. */
    List<WorkflowView> toViews(List<Workflow> workflows, UUID currentUserId) {
        return toViews(workflows, currentUserId, bookmarks.findBookmarkedIds(currentUserId));
    }

    /** Same mapping when the caller already knows which of the workflows the member saved. */
    List<WorkflowView> toViews(List<Workflow> workflows, UUID currentUserId, Set<UUID> bookmarkedIds) {
        Map<UUID, ServedDefinitions.ServedSteps> served = servedDefinitions.servedFor(workflows, currentUserId);
        return workflows.stream()
                .map(workflow -> servedView(workflow, served.get(workflow.getId()), currentUserId,
                        bookmarkedIds.contains(workflow.getId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChatWorkflowView> listChatCatalog(UUID userId) {
        return listVisibleWorkflows(userId).stream()
                .map(view -> new ChatWorkflowView(view.id(), view.name(),
                        view.steps().stream().map(WorkflowStepView::type).toList(), inputKind(view),
                        view.estimatedCredits(costs), view.inputFields()))
                .toList();
    }

    private static String inputKind(WorkflowView view) {
        if (!view.inputFields().isEmpty()) {
            return "form";
        }
        if (AdVideoWorkflow.isAdVideo(view.id())) {
            return "ad_video";
        }
        if ("document".equals(view.startInput())) {
            return "document";
        }
        boolean imageFirst = !view.steps().isEmpty() && "remote".equals(view.steps().getFirst().mode());
        return imageFirst ? "image" : "text";
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowView getVisibleWorkflow(UUID currentUserId, UUID workflowId) {
        Workflow workflow = workflowRepository.findVisibleTo(workflowId, currentUserId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId)));
        return servedView(workflow, servedDefinitions.servedFor(List.of(workflow), currentUserId).get(workflowId),
                currentUserId, bookmarks.existsByUserIdAndWorkflowId(currentUserId, workflowId));
    }

    /**
     * What a reader sees: the served steps, and for a member who does not own the workflow only each step's id,
     * order, name, type and mode (the owner's prompts stay with the owner). A built-in workflow has no private
     * author, so its steps are shown in full.
     */
    private WorkflowView servedView(Workflow workflow, ServedDefinitions.ServedSteps served, UUID viewerId,
            boolean bookmarked) {
        WorkflowView view = WorkflowMapper.toWorkflowView(workflow, served.steps(), registry::isRemote,
                registry::isAvailable, registry::snapshotsRunInputs, workflow.getPublishedVersionId(),
                served.version(), bookmarked).withInputFields(served.inputFields());
        boolean ownerOrBuiltIn = workflow.isSystemOwned() || workflow.getOwnerId().equals(viewerId);
        // Priced from the full served steps (equals the estimate endpoint's total) before they are stripped.
        return ownerOrBuiltIn ? view : WorkflowMapper.withoutStepContent(view, view.estimatedCredits(costs));
    }

    @Override
    @Transactional
    public WorkflowView createWorkflow(UUID ownerId, String name, boolean shared, List<NewWorkflowStep> steps) {
        writeAccess.validateDefinition(steps);
        requireNoFieldReferences(steps);
        writeAccess.requirePins(newPins(steps));
        return saveWithSteps(new Workflow(UUID.randomUUID(), ownerId, name, shared), steps);
    }

    @Override
    @Transactional
    public WorkflowView createDraft(UUID ownerId, String name, List<NewWorkflowStep> steps) {
        writeAccess.validateDefinition(steps);
        requireNoFieldReferences(steps);
        writeAccess.requirePins(newPins(steps));
        return saveWithSteps(Workflow.draft(UUID.randomUUID(), ownerId, name), steps);
    }

    private WorkflowView saveWithSteps(Workflow unsaved, List<NewWorkflowStep> steps) {
        Workflow workflow = workflowRepository.save(unsaved);

        List<WorkflowStep> stepEntities = new ArrayList<>();
        short order = 1;
        for (NewWorkflowStep step : steps) {
            stepEntities.add(
                    new WorkflowStep(UUID.randomUUID(), workflow.getId(), order, step.name(), step.type(),
                            step.inputRef(), step.config()));
            order++;
        }
        stepEntities = workflowStepRepository.saveAll(stepEntities);

        return WorkflowMapper.toWorkflowView(workflow, stepEntities, registry::isRemote, registry::isAvailable,
                registry::snapshotsRunInputs);
    }

    @Override
    @Transactional
    public WorkflowView createDraft(UUID ownerId, String name) {
        Workflow workflow = workflowRepository.save(Workflow.draft(UUID.randomUUID(), ownerId, name));
        return WorkflowMapper.toWorkflowView(workflow, List.of(), registry::isRemote, registry::isAvailable,
                registry::snapshotsRunInputs);
    }

    // Self-invocation skips the proxy, so each member entry point opens the transaction the row lock needs.
    @Override
    @Transactional
    public WorkflowView updateWorkflow(UUID callerId, UUID workflowId, UpdateWorkflow update) {
        return updateWorkflow(Caller.member(callerId), workflowId, update);
    }

    @Override
    @Transactional
    public WorkflowView setInputForm(UUID callerId, UUID workflowId, List<InputField> fields) {
        Workflow workflow = writeAccess.lockForWrite(Caller.member(callerId), workflowId);
        List<InputField> form = InputForm.normalized(fields);
        Map<String, LocalizedMessage> faults = InputForm.faults(form);
        if (!faults.isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.form.definition.invalid"),
                    INPUT_FORM_DEFINITION_INVALID, faults);
        }
        List<WorkflowStep> steps = stepsOf(workflow);
        List<InputField> before = InputForm.read(workflow.getInputForm());
        for (WorkflowStep step : steps) {
            // A reference that was already broken never blocks the change that may repair it.
            if (InputFormSteps.referenceFault(form, step.getInputRef()).isPresent()
                    && InputFormSteps.referenceFault(before, step.getInputRef()).isEmpty()) {
                LocalizedMessage reason = new LocalizedMessage("workflow.form.fieldInUse",
                        StepReferences.inputKey(step.getInputRef()).orElseThrow(), (int) step.getStepOrder());
                throw new UnprocessableEntityException(reason, INPUT_FORM_DEFINITION_INVALID,
                        Map.of("fields", reason));
            }
        }
        workflow.setInputForm(InputForm.write(form));
        workflowRepository.save(workflow);
        return WorkflowMapper.toWorkflowView(workflow, steps, registry::isRemote, registry::isAvailable,
                registry::snapshotsRunInputs, workflow.getPublishedVersionId(), null);
    }

    @Override
    public CheckedAnswers checkAnswers(List<InputField> fields, Map<String, Object> values) {
        Map<String, LocalizedMessage> errors = InputAnswers.errors(fields, values);
        Map<String, String> shown = new LinkedHashMap<>();
        Map<String, String> read = new LinkedHashMap<>();
        if (errors.isEmpty()) {
            Map<String, String> answers = InputAnswers.check(fields, values).values();
            fields.stream().filter(field -> answers.containsKey(field.key()))
                    .forEach(field -> shown.merge(field.label(), answers.get(field.key()),
                            (first, second) -> first + ", " + second));
            fields.forEach(field -> read.put(field.key(), answers.getOrDefault(field.key(), "")));
        }
        return new CheckedAnswers(shown, read, errors);
    }

    /** Refuses a step that reads an input field the workflow's form does not have or that holds a file. */
    private static void requireFieldReference(Workflow workflow, String inputRef) {
        InputFormSteps.referenceFault(InputForm.read(workflow.getInputForm()), inputRef).ifPresent(reason -> {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.definitionStep.referenceInvalid"),
                    REFERENCE_INVALID, Map.of("inputRef", reason));
        });
    }

    /** A workflow is created without an input form, so none of its first steps can read a field of one. */
    private static void requireNoFieldReferences(List<NewWorkflowStep> steps) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            String path = "steps[" + i + "].inputRef";
            InputFormSteps.referenceFault(List.of(), steps.get(i).inputRef())
                    .ifPresent(reason -> errors.put(path, reason));
        }
        if (!errors.isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.definitionStep.referenceInvalid"),
                    REFERENCE_INVALID, errors);
        }
    }

    @Override
    @Transactional
    public void deleteWorkflow(UUID callerId, UUID workflowId) {
        deleteWorkflow(Caller.member(callerId), workflowId);
    }

    @Override
    @Transactional
    public WorkflowStepView addStep(UUID callerId, UUID workflowId, NewStep step) {
        return addStep(Caller.member(callerId), workflowId, step);
    }

    @Override
    @Transactional
    public WorkflowStepView updateStep(UUID callerId, UUID workflowId, UUID stepId, StepEdit edit) {
        return updateStep(Caller.member(callerId), workflowId, stepId, edit);
    }

    @Override
    @Transactional
    public WorkflowView updateWorkflow(Caller caller, UUID workflowId, UpdateWorkflow update) {
        Workflow workflow = writeAccess.lockForWrite(caller, workflowId);
        if (update.name() != null && !update.name().equals(workflow.getName())) {
            workflow.rename(update.name());
        }
        if (update.allowFork() != null && update.allowFork() != workflow.isAllowFork()) {
            workflow.setAllowFork(update.allowFork());
        }
        if (update.generateInsight() != null && update.generateInsight() != workflow.isGenerateInsight()) {
            workflow.setGenerateInsight(update.generateInsight());
        }
        if (update.status() != null) {
            WorkflowStatus status = WorkflowStatus.valueOf(update.status().toUpperCase(Locale.ROOT));
            if (status != workflow.getStatus()) {
                workflow.changeStatus(status);
            }
        }
        workflowRepository.save(workflow);
        versionWriter.ensurePublishedPointer(workflow, caller.userId());
        return WorkflowMapper.toWorkflowView(workflow, stepsOf(workflow), registry::isRemote, registry::isAvailable,
                registry::snapshotsRunInputs, workflow.getPublishedVersionId(), null);
    }

    @Override
    @Transactional
    public void deleteWorkflow(Caller caller, UUID workflowId) {
        Workflow workflow = writeAccess.lockForWrite(caller, workflowId);
        workflow.markDeleted();
        workflowRepository.save(workflow);
        trash.deleted(workflow, caller.userId());
    }

    @Override
    @Transactional
    public WorkflowStepView addStep(Caller caller, UUID workflowId, NewStep step) {
        Workflow workflow = writeAccess.lockForWrite(caller, workflowId);
        requireMayAuthor(caller, workflow, step.type());
        int last = workflowStepRepository.findMaxStepOrder(workflow.getId());
        if (last >= Short.MAX_VALUE) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.definitionStep.tooMany"), null,
                    Map.of("steps", new LocalizedMessage("workflow.definitionStep.tooMany")));
        }
        requireObjectConfig(step.config());
        requireFieldReference(workflow, step.inputRef());
        if (step.position() != null) {
            if (step.position() < 1 || step.position() > last + 1) {
                throw new InvalidStepPositionException(new LocalizedMessage("workflow.definitionStep.positionInvalid"));
            }
            if (step.position() <= last) {
                return insertStep(workflow, step, step.position());
            }
        }
        List<NewWorkflowStep> definition = new ArrayList<>(WorkflowWriteAccess.definitionOf(stepsOf(workflow)));
        definition.add(new NewWorkflowStep(step.name(), step.type(), step.inputRef(), step.config()));
        writeAccess.validateDefinition(definition);
        writeAccess.requirePins(List.of(
                new StepPins.PinnedWrite(definition.size() - 1, step.type(), null, step.config())));
        UUID newId = UUID.randomUUID();
        List<StepReferences.Step> before = referenceStepsOf(stepsOf(workflow));
        List<StepReferences.Step> after = new ArrayList<>(before);
        after.add(new StepReferences.Step(newId, last + 1, step.name(), step.inputRef()));
        requireReferencesIntact(before, after, newId);

        WorkflowStep saved = workflowStepRepository.save(new WorkflowStep(newId, workflow.getId(),
                (short) (last + 1), step.name(), step.type(), step.inputRef(), step.config()));
        return WorkflowMapper.toStepView(saved, registry::isRemote);
    }

    /**
     * Places a step before the one now at {@code position}: later steps move up one and the references to them
     * follow, the same renumbering a delete or a reorder does. The new step's own reference is read against the list
     * as it will be, so it must name an earlier step than {@code position}.
     */
    private WorkflowStepView insertStep(Workflow workflow, NewStep step, int position) {
        List<WorkflowStep> steps = stepsOf(workflow);
        StepRenumbering.Plan plan = StepRenumbering.forInsert(rowsOf(steps), position);
        UUID newId = UUID.randomUUID();
        List<NewWorkflowStep> definition = new ArrayList<>(definitionOfPlan(plan.rows()));
        definition.add(position - 1, new NewWorkflowStep(step.name(), step.type(), step.inputRef(), step.config()));
        writeAccess.validateDefinition(definition);
        List<StepReferences.Step> after = new ArrayList<>(plan.rows().stream()
                .map(planned -> new StepReferences.Step(planned.row().id(), planned.row().order(),
                        planned.row().name(), planned.row().inputRef()))
                .toList());
        after.add(position - 1, new StepReferences.Step(newId, position, step.name(), step.inputRef()));
        requireReferencesIntact(referenceStepsOf(steps), after, newId);

        List<StepRenumbering.Planned> moved = plan.rows().stream().filter(StepRenumbering.Planned::orderChanged)
                .toList();
        workflowStepRepository.parkOrders(workflow.getId(), moved.stream().map(planned -> planned.row().id()).toList());
        for (StepRenumbering.Planned planned : moved) {
            workflowStepRepository.setOrder(planned.row().id(), (short) planned.row().order());
        }
        applyReferenceRewrites(workflow, plan.rows());
        WorkflowStep saved = workflowStepRepository.save(new WorkflowStep(newId, workflow.getId(), (short) position,
                step.name(), step.type(), step.inputRef(), step.config()));
        return WorkflowMapper.toStepView(saved, registry::isRemote);
    }

    @Override
    @Transactional
    public WorkflowStepView updateStep(Caller caller, UUID workflowId, UUID stepId, StepEdit edit) {
        Workflow workflow = writeAccess.lockForWrite(caller, workflowId);
        WorkflowStep step = workflowStepRepository.findById(stepId)
                .filter(found -> found.getWorkflowId().equals(workflow.getId()))
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.definitionStep.notFound",
                        stepId)));
        requireMayAuthor(caller, workflow, step.getType());
        requireCapabilityKept(step, edit);
        requireObjectConfig(edit.config());
        String name = edit.name() == null ? step.getName() : emptyToNull(edit.name());
        String inputRef = edit.inputRef() == null ? step.getInputRef() : emptyToNull(edit.inputRef());
        String config = edit.config() == null ? step.getConfig() : edit.config();
        if (!Objects.equals(inputRef, step.getInputRef())) {
            requireFieldReference(workflow, inputRef);
        }

        List<WorkflowStep> stored = stepsOf(workflow);
        List<NewWorkflowStep> definition = stored.stream()
                .map(other -> other.getId().equals(stepId)
                        ? new NewWorkflowStep(name, step.getType(), inputRef, config)
                        : new NewWorkflowStep(other.getName(), other.getType(), other.getInputRef(),
                                other.getConfig()))
                .toList();
        writeAccess.validateDefinition(definition);
        writeAccess.requirePins(List.of(new StepPins.PinnedWrite(
                stored.stream().map(WorkflowStep::getId).toList().indexOf(stepId), step.getType(), step.getConfig(),
                config)));
        List<StepReferences.Step> before = referenceStepsOf(stepsOf(workflow));
        List<StepReferences.Step> after = before.stream()
                .map(other -> other.id().equals(stepId)
                        ? new StepReferences.Step(stepId, other.order(), name, inputRef)
                        : other)
                .toList();
        boolean changesReference = !Objects.equals(inputRef, step.getInputRef());
        requireReferencesIntact(before, after, changesReference ? stepId : null);

        step.edit(name, config, inputRef);
        return WorkflowMapper.toStepView(workflowStepRepository.save(step), registry::isRemote);
    }

    @Override
    @Transactional
    public void deleteStep(UUID callerId, UUID workflowId, UUID stepId) {
        deleteStep(Caller.member(callerId), workflowId, stepId);
    }

    @Override
    @Transactional
    public WorkflowView reorderSteps(UUID callerId, UUID workflowId, List<UUID> stepIds) {
        return reorderSteps(Caller.member(callerId), workflowId, stepIds);
    }

    @Override
    @Transactional
    public void deleteStep(Caller caller, UUID workflowId, UUID stepId) {
        Workflow workflow = writeAccess.lockForWrite(caller, workflowId);
        List<WorkflowStep> steps = stepsOf(workflow);
        if (steps.stream().noneMatch(step -> step.getId().equals(stepId))) {
            throw new NotFoundException(new LocalizedMessage("workflow.definitionStep.notFound", stepId));
        }
        StepRenumbering.Outcome outcome = StepRenumbering.forDelete(rowsOf(steps), stepId);
        if (outcome instanceof StepRenumbering.Referenced referenced) {
            String readers = referenced.readers().stream().map(String::valueOf).collect(Collectors.joining(", "));
            throw new ConflictException(
                    new LocalizedMessage("workflow.definitionStep.referenced", referenced.deletedOrder(), readers));
        }
        List<StepRenumbering.Planned> planned = ((StepRenumbering.Plan) outcome).rows();
        writeAccess.validateDefinition(definitionOfPlan(planned));

        workflowStepRepository.deleteById(stepId);
        for (StepRenumbering.Planned step : planned) {
            if (step.orderChanged()) {
                workflowStepRepository.setOrder(step.row().id(), (short) step.row().order());
            }
        }
        applyReferenceRewrites(workflow, planned);
    }

    @Override
    @Transactional
    public WorkflowView reorderSteps(Caller caller, UUID workflowId, List<UUID> stepIds) {
        Workflow workflow = writeAccess.lockForWrite(caller, workflowId);
        List<WorkflowStep> steps = stepsOf(workflow);
        StepRenumbering.Outcome outcome = StepRenumbering.forOrder(rowsOf(steps), stepIds);
        switch (outcome) {
            case StepRenumbering.Unchanged unchanged -> {
                return WorkflowMapper.toWorkflowView(workflow, steps, registry::isRemote, registry::isAvailable,
                        registry::snapshotsRunInputs);
            }
            case StepRenumbering.Stale stale ->
                throw new ConflictException(new LocalizedMessage("workflow.definitionStep.orderStale"));
            case StepRenumbering.Duplicate duplicate -> {
                LocalizedMessage reason = new LocalizedMessage("workflow.definitionStep.orderDuplicate");
                throw new UnprocessableEntityException(reason, ORDER_INVALID, Map.of("stepIds", reason));
            }
            case StepRenumbering.ForwardReference forward -> {
                LocalizedMessage reason = new LocalizedMessage("workflow.definitionStep.orderForward");
                Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
                forward.newIndexes().forEach(index -> errors.put("steps[" + index + "].inputRef", reason));
                throw new UnprocessableEntityException(reason, ORDER_INVALID, errors);
            }
            case StepRenumbering.Referenced referenced ->
                throw new IllegalStateException("A reorder cannot refuse a step as referenced");
            case StepRenumbering.Plan plan -> {
                writeAccess.validateDefinition(definitionOfPlan(plan.rows()));
                List<UUID> moved = plan.rows().stream()
                        .filter(StepRenumbering.Planned::orderChanged)
                        .map(step -> step.row().id())
                        .toList();
                workflowStepRepository.parkOrders(workflow.getId(), moved);
                for (StepRenumbering.Planned step : plan.rows()) {
                    if (step.orderChanged()) {
                        workflowStepRepository.setOrder(step.row().id(), (short) step.row().order());
                    }
                }
                List<WorkflowStep> reloaded = applyReferenceRewrites(workflow, plan.rows());
                return WorkflowMapper.toWorkflowView(workflow, reloaded, registry::isRemote, registry::isAvailable,
                        registry::snapshotsRunInputs);
            }
        }
    }

    /**
     * Reloads the steps after the native order writes (they clear the persistence context) and gives each step
     * whose references the planner rewrote its new {@code inputRef} and {@code config}; dirty checking saves them.
     */
    private List<WorkflowStep> applyReferenceRewrites(Workflow workflow, List<StepRenumbering.Planned> planned) {
        List<WorkflowStep> reloaded = stepsOf(workflow);
        for (StepRenumbering.Planned step : planned) {
            if (!step.referencesChanged()) {
                continue;
            }
            reloaded.stream()
                    .filter(stored -> stored.getId().equals(step.row().id()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Step vanished during renumbering: "
                            + step.row().id()))
                    .edit(step.row().name(), step.row().config(), step.row().inputRef());
        }
        return reloaded;
    }

    private static List<StepRenumbering.Row> rowsOf(List<WorkflowStep> steps) {
        return steps.stream()
                .map(step -> new StepRenumbering.Row(step.getId(), step.getStepOrder(), step.getType(),
                        step.getName(), step.getInputRef(), step.getConfig()))
                .toList();
    }

    private static List<NewWorkflowStep> definitionOfPlan(List<StepRenumbering.Planned> planned) {
        return planned.stream()
                .map(step -> new NewWorkflowStep(step.row().name(), step.row().type(), step.row().inputRef(),
                        step.row().config()))
                .toList();
    }

    private static List<StepReferences.Step> referenceStepsOf(List<WorkflowStep> steps) {
        return steps.stream()
                .map(step -> new StepReferences.Step(step.getId(), step.getStepOrder(), step.getName(),
                        step.getInputRef()))
                .toList();
    }

    /**
     * Refuses a write whose touched step reads a broken reference, or that turns another step's clean
     * reference broken. A reference that was already broken and is left as is never blocks the write.
     */
    private static void requireReferencesIntact(List<StepReferences.Step> before, List<StepReferences.Step> after,
            UUID touchedId) {
        Map<UUID, StepReferences.Problem> problemsBefore = StepReferences.analyze(before);
        Map<UUID, StepReferences.Problem> problemsAfter = StepReferences.analyze(after);
        if (touchedId != null && problemsAfter.containsKey(touchedId)) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.definitionStep.referenceInvalid"),
                    REFERENCE_INVALID, Map.of("inputRef", referenceReason(problemsAfter.get(touchedId))));
        }
        List<StepReferences.Step> broken = after.stream()
                .filter(reader -> problemsAfter.containsKey(reader.id()) && !problemsBefore.containsKey(reader.id())
                        && before.stream().anyMatch(old -> old.id().equals(reader.id())))
                .sorted(Comparator.comparingInt(StepReferences.Step::order))
                .toList();
        if (!broken.isEmpty()) {
            String name = problemsAfter.get(broken.get(0).id()).detail();
            String readers = broken.stream().map(reader -> String.valueOf(reader.order()))
                    .collect(Collectors.joining(", "));
            throw new ConflictException(new LocalizedMessage("workflow.definitionStep.nameReferenced", name, readers));
        }
    }

    /**
     * A step that reads a member connector (a connector call, a drive read, a delivery) runs with the owner's
     * credential, so only the owner may add or edit one; an admin passes {@link WorkflowWriteAccess#lockForWrite} on
     * any workflow but is refused here.
     */
    private static void requireMayAuthor(Caller caller, Workflow workflow, String stepType) {
        if (ConnectorStepOwnerGuard.readsMemberConnector(stepType)
                && !ConnectorStepOwnerGuard.mayAuthor(caller.userId(), workflow.getOwnerId())) {
            throw new LocalizedStatusException(HttpStatus.FORBIDDEN, new LocalizedMessage("workflow.notOwner"));
        }
    }

    private static LocalizedMessage referenceReason(StepReferences.Problem problem) {
        boolean positional = !problem.detail().isEmpty() && problem.detail().chars().allMatch(Character::isDigit);
        return switch (problem.kind()) {
            case MALFORMED -> new LocalizedMessage("workflow.reference.malformed");
            case UNKNOWN_STEP -> positional
                    ? new LocalizedMessage("workflow.reference.unknownOrder", problem.detail())
                    : new LocalizedMessage("workflow.reference.unknownName", problem.detail());
            case AMBIGUOUS_NAME -> new LocalizedMessage("workflow.reference.ambiguousName", problem.detail());
            case NOT_EARLIER -> new LocalizedMessage("workflow.reference.notEarlier", problem.detail());
        };
    }

    /**
     * A stored step keeps its type, and an iterate step its child type: the edit is refused before any other check
     * on its body, so a refused body changes nothing.
     */
    private static void requireCapabilityKept(WorkflowStep step, StepEdit edit) {
        CapabilityLock.Kind lock =
                CapabilityLock.violation(step.getType(), edit.type(), step.getConfig(), edit.config());
        if (lock == null) {
            return;
        }
        String label = step.getName() == null || step.getName().isBlank() ? "#" + step.getStepOrder()
                : step.getName();
        LocalizedMessage reason = lock == CapabilityLock.Kind.TYPE
                ? new LocalizedMessage("workflow.capabilityLocked", label, step.getType(), edit.type())
                : new LocalizedMessage("workflow.capabilityLocked.child", label,
                        CapabilityLock.childType(step.getConfig()), CapabilityLock.childType(edit.config()));
        throw new UnprocessableEntityException(reason, "CAPABILITY_LOCKED",
                Map.of(lock == CapabilityLock.Kind.TYPE ? "type" : "config", reason));
    }

    private static List<StepPins.PinnedWrite> newPins(List<NewWorkflowStep> steps) {
        List<StepPins.PinnedWrite> writes = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            writes.add(new StepPins.PinnedWrite(i, steps.get(i).type(), null, steps.get(i).config()));
        }
        return writes;
    }

    /** Runs before the step-list validation, so a config that is not an object is always a 422 on {@code config}. */
    private static void requireObjectConfig(String config) {
        if (config == null) {
            return;
        }
        if (config.length() > MAX_CONFIG_CHARS) {
            throw configRefused(new LocalizedMessage("workflow.definitionStep.configTooLarge", MAX_CONFIG_CHARS));
        }
        JsonNode parsed;
        try {
            parsed = CONFIG_READER.readTree(config);
        } catch (JsonProcessingException e) {
            throw configRefused(new LocalizedMessage("workflow.incomplete.configNotObject"));
        }
        if (!parsed.isObject()) {
            throw configRefused(new LocalizedMessage("workflow.incomplete.configNotObject"));
        }
    }

    private static UnprocessableEntityException configRefused(LocalizedMessage reason) {
        return new UnprocessableEntityException(reason, null, Map.of("config", reason));
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private List<WorkflowStep> stepsOf(Workflow workflow) {
        return workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId());
    }
}

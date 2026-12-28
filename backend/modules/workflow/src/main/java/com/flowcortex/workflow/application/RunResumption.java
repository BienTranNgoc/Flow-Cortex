package com.flowcortex.workflow.application;

import com.flowcortex.workflow.application.advideo.AdVideoClipPair;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaError;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.RunResumeRules.Kind;
import com.flowcortex.workflow.application.RunResumeRules.Refused;
import com.flowcortex.workflow.application.RunResumeRules.StepState;
import com.flowcortex.workflow.application.RunResumeRules.Verdict;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepOutputVersion;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepOutputVersionRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A member getting a failed run going again from one of its steps: retry re-arms the failed step as
 * its next attempt and continues the run; reset re-arms it and leaves the run stopped; execute
 * starts the first step that has not completed. Which operation is allowed is decided by {@link
 * RunResumeRules}; each write is a conditional {@code UPDATE} taken under the run's row lock, so two
 * callers racing on one failure have exactly one winner. Dispatch happens after commit, through
 * {@link WorkflowRunResumedEvent}.
 */
@Service
public class RunResumption {

    private static final Logger LOG = LoggerFactory.getLogger(RunResumption.class);

    private enum Operation {
        RETRY("retry"), RESET("reset"), EXECUTE("execute");

        private final String logName;

        Operation(String logName) {
            this.logName = logName;
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper OUTPUTS_READER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final TypeReference<List<MediaOutput>> OUTPUTS = new TypeReference<>() { };

    private final WorkflowRepository workflowRepository;
    private final WorkflowRunRepository workflowRunRepository;
    private final RunStepRepository runStepRepository;
    private final RunStepOutputVersionRepository versionRepository;
    private final StepExecutorRegistry registry;
    private final MediaJobs mediaJobs;
    private final TransactionTemplate transactionTemplate;
    private final RunUpdates runUpdates;
    private final RunStartGuards runStartGuards;
    private final ApplicationEventPublisher events;
    private final RunViewFactsFactory viewFacts;
    private final DeliveryRepeats deliveryRepeats;
    private final boolean workflowEnabled;

    RunResumption(WorkflowRepository workflowRepository, WorkflowRunRepository workflowRunRepository,
            RunStepRepository runStepRepository, RunStepOutputVersionRepository versionRepository,
            StepExecutorRegistry registry, MediaJobs mediaJobs, TransactionTemplate transactionTemplate,
            RunUpdates runUpdates, RunStartGuards runStartGuards, ApplicationEventPublisher events,
            RunViewFactsFactory viewFacts, DeliveryRepeats deliveryRepeats,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled) {
        this.viewFacts = viewFacts;
        this.deliveryRepeats = deliveryRepeats;
        this.workflowRepository = workflowRepository;
        this.runStartGuards = runStartGuards;
        this.workflowRunRepository = workflowRunRepository;
        this.runStepRepository = runStepRepository;
        this.versionRepository = versionRepository;
        this.registry = registry;
        this.mediaJobs = mediaJobs;
        this.transactionTemplate = transactionTemplate;
        this.runUpdates = runUpdates;
        this.events = events;
        this.workflowEnabled = workflowEnabled;
    }

    /**
     * Runs the failed step again as its next attempt, in the same run, which continues to its end.
     * @throws NotFoundException if the run or the step is not the caller's
     * @throws ConflictException if the run or step is not in a state the operation accepts, or the run's input files expired
     * @throws LocalizedStatusException 503 when workflows, the media engine or dubbing are switched off
     * <p>Once the state refusals pass, the run-start guards judge this one step before it is re-armed (402 credits,
     * 422 readiness, as a start); {@code acknowledgeCost} is the member's confirmation of a cost above the balance.
     */
    public RunView retryStep(UUID callerId, UUID runId, UUID stepId, boolean acknowledgeCost) {
        return resume(Operation.RETRY, callerId, runId, stepId, acknowledgeCost);
    }

    /** Puts the failed step back to pending as its next attempt; nothing runs and the run stays failed. */
    public RunView resetStep(UUID callerId, UUID runId, UUID stepId) {
        return resume(Operation.RESET, callerId, runId, stepId, false);
    }

    /** Starts the run's first step that has not completed, re-opening the run when it is failed. */
    public RunView executeStep(UUID callerId, UUID runId, UUID stepId, boolean acknowledgeCost) {
        return resume(Operation.EXECUTE, callerId, runId, stepId, acknowledgeCost);
    }

    private RunView resume(Operation operation, UUID callerId, UUID runId, UUID stepId, boolean acknowledgeCost) {
        WorkflowRun run = workflowRunRepository.findByIdAndOwnerId(runId, callerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId),
                        "workflow.run.notFound"));
        SystemWorkflows.refuseFilmRunChange(run.getWorkflowId());
        List<RunStep> steps = runStepRepository.findByRunIdOrderByStepOrderAsc(runId);
        List<StepState> states = steps.stream()
                .map(step -> new StepState(step.getId(), step.getStepOrder(), step.getType(), step.getStatus(),
                        step.getErrorCode(), step.getAttempt()))
                .toList();

        Verdict verdict = operation == Operation.EXECUTE
                ? RunResumeRules.forExecute(run.getStatus(), states, stepId)
                : RunResumeRules.forRetry(run.getStatus(), states, stepId);
        if (verdict instanceof Refused refused) {
            LOG.info("Run resume: op={} outcome=refused kind={} runId={} stepId={}", operation.logName, refused.kind(),
                    runId, stepId);
            throw refusal(refused.kind(), stepId);
        }

        RunStep step = steps.stream().filter(candidate -> candidate.getId().equals(stepId)).findFirst().orElseThrow();
        List<MediaJobInput> bound = mediaJobs.boundRunInputs(runId).stream().map(MediaAssetInput::input).toList();
        short attempt = step.getAttempt();
        if (operation != Operation.RESET) {
            requireAvailable(steps);
            requireInputsStored(run, bound, steps);
        }
        Optional<RunStep> companion = parallelClipCompanion(operation, run, steps, step);
        if (operation != Operation.RESET) {
            // The credit check comes after every state refusal that can be read without the run's lock. The
            // running-items count is read here too, so a step with running items is refused as itemsRunning
            // before it is priced; the same count is read again under the lock below, which stays the decider.
            if (operation == Operation.RETRY && runStepRepository.countRunningChildrenOfAnyAttempt(stepId) > 0) {
                logRefusal(operation, "items_running", runId, stepId, attempt);
                throw conflict(new LocalizedMessage("workflow.runStep.itemsRunning"));
            }
            // The same credit and readiness verdict as a start, over this one step; a refusal changes nothing.
            // A retry that carries over every item charges nothing (the iterate step itself is free), so
            // there is nothing to check and even a member at zero balance may retry.
            pricedDef(operation, step).ifPresent(def -> runStartGuards.checkDefs(callerId, run.getWorkflowId(),
                    List.of(def), new StartContext(acknowledgeCost)));
        }
        // A claim overwrites a step's stored input with the resolved one, so it is rebuilt, never kept.
        String restoredInput = storedInput(run, steps, step, bound);

        transactionTemplate.executeWithoutResult(status -> {
            workflowRunRepository.lockById(runId);
            // A fail-fast or timed-out iterate step leaves its running items to finish; a new attempt that
            // started beside them would pay for and run those items again. No item can start once the step
            // has failed, so under the run's lock this count only falls.
            if (operation != Operation.EXECUTE && runStepRepository.countRunningChildrenOfAnyAttempt(stepId) > 0) {
                logRefusal(operation, "items_running", runId, stepId, attempt);
                throw conflict(new LocalizedMessage("workflow.runStep.itemsRunning"));
            }
            if (operation != Operation.EXECUTE
                    && runStepRepository.reArm(stepId, runId, attempt, restoredInput) == 0) {
                logRefusal(operation, "step_not_failed", runId, stepId, attempt);
                throw conflict(new LocalizedMessage("workflow.runStep.notFailed"));
            }
            if (companion.isPresent() && runStepRepository.reArm(companion.get().getId(), runId,
                    companion.get().getAttempt(), restoredInput) == 0) {
                logRefusal(operation, "companion_not_failed", runId, companion.get().getId(),
                        companion.get().getAttempt());
                throw conflict(new LocalizedMessage("workflow.runStep.notFailed"));
            }
            boolean reopen = operation == Operation.RETRY
                    || (operation == Operation.EXECUTE && run.getStatus() == RunStatus.ERROR);
            if (reopen && workflowRunRepository.reopen(runId, callerId) == 0) {
                logRefusal(operation, "run_not_reopened", runId, stepId, attempt);
                throw operation == Operation.RETRY
                        ? conflict(new LocalizedMessage("workflow.run.notFailed"))
                        : conflict(new LocalizedMessage("workflow.run.notResumable"));
            }
            runUpdates.touched(runId);
            if (operation != Operation.RESET) {
                events.publishEvent(new WorkflowRunResumedEvent(runId));
            }
        });
        LOG.info("Run resume: op={} outcome=resumed runId={} stepId={} attempt={}", operation.logName, runId, stepId,
                operation == Operation.EXECUTE ? attempt : attempt + 1);
        return currentView(callerId, runId);
    }

    /**
     * The config the credit check prices. A start prices an iterate step at its {@code maxItems} ceiling, but a
     * retry carries over every item an earlier attempt completed on the same input (see
     * {@code IterateStepExecutor}) and pays only for the others, so a retried iterate step is priced at its
     * items that will run again. Read from the stored input, which a retry of a failed step re-reads as it
     * was; an input that is not a list, or any other step, is priced as a start would. Empty when every item
     * is carried over: the retry then charges nothing and needs no check.
     */
    private Optional<StepDef> pricedDef(Operation operation, RunStep step) {
        String config = step.getConfig();
        StepDef asStarted = new StepDef(step.getStepOrder(), step.getType(), step.getType(), config,
                step.getInputRef());
        if (operation != Operation.RETRY || !IterateStepConfig.TYPE.equals(step.getType())
                || IterateStepConfig.fault(config) != null) {
            return Optional.of(asStarted);
        }
        IterateStepConfig iterate = IterateStepConfig.parse(config);
        if (!(IterateItems.classify(step.getInput(), iterate.maxItems()) instanceof IterateItems.Items items)) {
            return Optional.of(asStarted);
        }
        Map<Integer, String> reusable = new HashMap<>();
        for (RunStep child : runStepRepository.findLatestCompletedChildren(step.getId(),
                (short) (step.getAttempt() + 1))) {
            reusable.put(child.getItemIndex().intValue(), child.getInput());
        }
        int rerun = 0;
        for (int index = 0; index < items.inputs().size(); index++) {
            if (!items.inputs().get(index).equals(reusable.get(index))) {
                rerun++;
            }
        }
        if (rerun == 0) {
            return Optional.empty();
        }
        return Optional.of(new StepDef(step.getStepOrder(), step.getType(), step.getType(),
                IterateStepConfig.withMaxItems(config, rerun), step.getInputRef()));
    }

    /**
     * Ad Video's parallel clips cancel each other: when one fails, the other ends in error with
     * {@code sibling_failed} without ever failing itself. Such a clip is re-armed together with the clip
     * being resumed, as its own next attempt (its earlier charge was refunded), or the run would be
     * re-opened with a clip the arbiter halts on. A clip that failed for its own reason is the member's
     * to reset, so resuming the other clip is refused rather than re-arming it unasked.
     */
    private Optional<RunStep> parallelClipCompanion(Operation operation, WorkflowRun run, List<RunStep> steps,
            RunStep step) {
        Optional<RunStep> sibling = AdVideoClipPair.match(run.getWorkflowId(), steps)
                .flatMap(pair -> pair.siblingOf(step.getId()))
                .filter(clip -> clip.getStatus() == RunStepStatus.ERROR);
        if (sibling.isEmpty() || MediaError.Code.SIBLING_FAILED.value().equals(sibling.get().getErrorCode())) {
            return sibling;
        }
        if (operation == Operation.RESET) {
            return Optional.empty();
        }
        LOG.info("Run resume: op={} outcome=refused kind=sibling_clip_failed runId={} stepId={}",
                operation.logName, run.getId(), step.getId());
        throw conflict(new LocalizedMessage("workflow.runStep.siblingClipFailed"));
    }

    /**
     * Retries a finished run as a new run: the steps before {@code fromStepOrder} (default: the first that did
     * not complete) are carried over completed with their stored objects copied, the rest run again. The
     * original run is left as it was.
     * @throws NotFoundException if the run is not the caller's, or its workflow is no longer visible to them
     * @throws ConflictException if the run is not finished, or a stored object it needs is gone
     * @param acknowledgeRepeat the member agreed to send again the messages an earlier run sent or may have sent
     * @throws UnprocessableEntityException if {@code fromStepOrder} is not a valid start, or with
     *     {@link DeliveryRepeats#CODE} when a step that runs again would repeat a message nobody agreed to repeat
     * @throws LocalizedStatusException 400 for a Ad Video run, 503 when workflows or the media engine are off
     */
    public RunView retryRun(UUID callerId, UUID runId, Integer fromStepOrder, boolean acknowledgeCost,
            boolean acknowledgeRepeat) {
        if (!workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.disabled"));
        }
        WorkflowRun original = workflowRunRepository.findByIdAndOwnerId(runId, callerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId),
                        "workflow.run.notFound"));
        if (AdVideoWorkflow.isAdVideo(original.getWorkflowId())) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.run.retry.adVideo"));
        }
        SystemWorkflows.refuseFilmRunChange(original.getWorkflowId());
        List<RunStep> steps = runStepRepository.findByRunIdOrderByStepOrderAsc(runId);
        List<StepState> states = steps.stream()
                .map(step -> new StepState(step.getId(), step.getStepOrder(), step.getType(), step.getStatus(),
                        step.getErrorCode(), step.getAttempt()))
                .toList();
        Verdict verdict = RunResumeRules.forRunRetry(original.getStatus(), states, fromStepOrder);
        if (verdict instanceof Refused refused) {
            LOG.info("Run resume: op=retryRun outcome=refused kind={} runId={}", refused.kind(), runId);
            throw runRetryRefusal(refused.kind());
        }
        int from = ((RunResumeRules.Allowed) verdict).fromStepOrder();

        // No member can see a system-made workflow: owning the run, checked above, is enough for its retry.
        if (!SystemWorkflows.isSystemMade(original.getWorkflowId())) {
            workflowRepository.findVisibleTo(original.getWorkflowId(), callerId)
                    .orElseThrow(() -> new NotFoundException(
                            new LocalizedMessage("workflow.notFound", original.getWorkflowId()), "workflow.notFound"));
        }
        List<RunStep> reusedSteps = steps.stream().filter(step -> step.getStepOrder() < from).toList();
        List<RunStep> tail = steps.stream().filter(step -> step.getStepOrder() >= from).toList();
        requireAvailableToRun(tail);
        Instant now = Instant.now();
        if (!acknowledgeRepeat) {
            // Before the guards: the clip guard takes a place of the day, which a refusal here would waste.
            deliveryRepeats.requireNothingSentBy(tail);
        }
        runStartGuards.checkNewRunDefs(callerId, original.getWorkflowId(), tail.stream()
                .map(step -> new StepDef(step.getStepOrder(), step.getType(), step.getType(), step.getConfig(),
                        step.getInputRef()))
                .toList(), new StartContext(acknowledgeCost));

        UUID newRunId = UUID.randomUUID();
        List<MediaAssetInput> originalInputs = mediaJobs.boundRunInputs(runId);
        List<MediaAssetInput> copies = copyRunInputs(newRunId, originalInputs);
        List<MediaJobInput> copiedInputs = copies.stream().map(MediaAssetInput::input).toList();
        Map<UUID, String> reusedOutputs = new HashMap<>();
        Map<UUID, List<MediaOutput>> reusedCopies = new HashMap<>();
        for (RunStep step : reusedSteps) {
            List<MediaOutput> stored = storedOutputs(step);
            if (stored.isEmpty()) {
                continue;
            }
            List<MediaOutput> copied = copyOutputs(runId, newRunId, step.getStepOrder(), stored);
            reusedCopies.put(step.getId(), copied);
            reusedOutputs.put(step.getId(), write(copied));
        }

        String options = original.getOptions();
        RunView view = transactionTemplate.execute(status -> {
            WorkflowRun unsaved = new WorkflowRun(newRunId, original.getWorkflowId(),
                    callerId, original.getInput(), options, Instant.now())
                    .withRepeatConfirmedAt(acknowledgeRepeat ? now : null)
                    .withInputValues(original.getInputValues());
            if (SystemWorkflows.isSystemMade(original.getWorkflowId())) {
                // Every run of a system-made workflow shares its name, so the title is what tells them apart.
                unsaved.rename(original.getTitle());
            }
            WorkflowRun created = workflowRunRepository.save(unsaved);
            if (!copies.isEmpty()) {
                mediaJobs.bindRunInputs(newRunId, copies);
            }
            List<RunStep> carried = new ArrayList<>();
            Map<UUID, UUID> newIds = new HashMap<>();
            for (RunStep step : reusedSteps) {
                UUID newStepId = UUID.randomUUID();
                newIds.put(step.getId(), newStepId);
                carried.add(RunStep.reused(newStepId, newRunId, step.getStepOrder(), step.getType(), step.getInput(),
                        step.getConfig(), step.getInputRef(), step.getOutput(), reusedOutputs.get(step.getId()),
                        step.getStartedAt(), step.getFinishedAt(), step.getEditedOutput(), step.getEditedAt(),
                        step.getEditDiffPct(), step.getEditedOutput() == null ? 0 : 1).repeating(step)
                        .reusedFrom(step.getId()));
            }
            for (RunStep step : tail) {
                carried.add(new RunStep(UUID.randomUUID(), newRunId, step.getStepOrder(), step.getType(),
                        storedInput(original, steps, step, copiedInputs), step.getConfig(), step.getInputRef())
                        .repeating(step));
            }
            List<RunStep> saved = runStepRepository.saveAll(carried);
            carryEditHistory(reusedSteps, newIds);
            for (RunStep step : reusedSteps) {
                List<MediaOutput> copied = reusedCopies.get(step.getId());
                if (copied != null && registry.isRemote(step.getType())) {
                    mediaJobs.registerOutputs(callerId, newRunId, newIds.get(step.getId()), step.getStepOrder(), (short) 1,
                            copied);
                }
            }
            runUpdates.touched(newRunId);
            events.publishEvent(new WorkflowRunStartedEvent(newRunId));
            return WorkflowMapper.toRunView(created, saved, List.of(), registry::isRemote, mediaJobs::isDownloadable,
                    viewFacts.of(created, saved));
        });
        LOG.info("Run resume: op=retryRun outcome=created runId={} newRunId={} fromStepOrder={}", runId, newRunId, from);
        return view;
    }

    /**
     * Stores each carried edit's field values as version 1 of its new step, so an undo of the carried edit clears
     * it and an undo after a later edit returns to it. Runs in the transaction that saved the new steps.
     */
    private void carryEditHistory(List<RunStep> reusedSteps, Map<UUID, UUID> newIds) {
        for (RunStep step : reusedSteps) {
            if (step.getEditedOutput() == null) {
                continue;
            }
            versionRepository.save(new RunStepOutputVersion(UUID.randomUUID(), newIds.get(step.getId()), 1,
                    writeValues(EditedOutput.values(step.getType(), step.getEditedOutput())), Instant.now()));
        }
    }

    private static String writeValues(Map<String, String> values) {
        try {
            return JSON.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Edit values could not be serialized", e);
        }
    }

    /** The stored input of {@code step} over the {@code bound} inputs, by the rule run start uses. */
    private String storedInput(WorkflowRun run, List<RunStep> steps, RunStep step, List<MediaJobInput> bound) {
        boolean takesUpload = registry.snapshotsUpload(steps.stream().map(RunStep::getType).toList(),
                steps.indexOf(step));
        return RunInputShape.forStep(run.getWorkflowId(), step.getConfig(), takesUpload,
                RunInputShape.storedInput(bound), bound);
    }

    private List<MediaAssetInput> copyRunInputs(UUID newRunId, List<MediaAssetInput> inputs) {
        if (inputs.isEmpty()) {
            return List.of();
        }
        try {
            return mediaJobs.copyRunInputs(newRunId, inputs);
        } catch (UploadRejectedException e) {
            throw conflict(new LocalizedMessage("workflow.run.retry.objectGone", 0));
        }
    }

    private List<MediaOutput> copyOutputs(UUID fromRunId, UUID toRunId, int stepOrder, List<MediaOutput> stored) {
        try {
            return mediaJobs.copyStepOutputs(fromRunId, toRunId, stepOrder, stored);
        } catch (UploadRejectedException e) {
            throw conflict(new LocalizedMessage("workflow.run.retry.objectGone", stepOrder));
        }
    }

    private static List<MediaOutput> storedOutputs(RunStep step) {
        if (step.getOutputs() == null || step.getOutputs().isBlank()) {
            return List.of();
        }
        try {
            return OUTPUTS_READER.readValue(step.getOutputs(), OUTPUTS);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored outputs of step " + step.getId() + " are not readable", e);
        }
    }

    private static String write(List<MediaOutput> outputs) {
        try {
            return JSON.writeValueAsString(outputs);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Step outputs could not be serialized", e);
        }
    }

    private RuntimeException runRetryRefusal(Kind kind) {
        return switch (kind) {
            case RUN_NOT_FINISHED -> conflict(new LocalizedMessage("workflow.run.notFinished"));
            case FROM_INVALID -> new UnprocessableEntityException(new LocalizedMessage("workflow.run.retry.fromInvalid"),
                    "WORKFLOW_RETRY_FROM_INVALID",
                    Map.of("fromStepOrder", new LocalizedMessage("workflow.run.retry.fromInvalid")));
            default -> new IllegalStateException(kind + " is not a verdict of a run retry");
        };
    }

    private void requireAvailable(List<RunStep> steps) {
        if (!workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.disabled"));
        }
        requireAvailableToRun(steps.stream().filter(step -> step.getStatus() != RunStepStatus.COMPLETED).toList());
    }

    private void requireAvailableToRun(List<RunStep> remaining) {
        if (remaining.stream().anyMatch(step -> registry.isRemote(step.getType())) && !mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
        Optional<StepExecutor> unavailable = registry.firstUnavailable(remaining.stream()
                .flatMap(step -> IterateStepConfig.effectiveTypes(step.getType(), step.getConfig()).stream())
                .toList());
        if (unavailable.isPresent()) {
            throw unavailable.get().unavailableRefusal();
        }
    }

    /** Run inputs expire; a step that would read an expired one fails after being charged, so refuse first. */
    private void requireInputsStored(WorkflowRun run, List<MediaJobInput> bound, List<RunStep> steps) {
        boolean readerLeft = steps.stream().anyMatch(step -> step.getStatus() != RunStepStatus.COMPLETED
                && storedInput(run, steps, step, bound) != null);
        if (!bound.isEmpty() && readerLeft && !mediaJobs.runInputsStored(run.getId())) {
            throw conflict(new LocalizedMessage("workflow.run.retry.objectGone", 0));
        }
    }

    /** A 409 whose machine {@code code} is the message key, so a client branches on it and never on the text. */
    private static ConflictException conflict(LocalizedMessage detail) {
        return new ConflictException(detail, detail.code());
    }

    private RuntimeException refusal(Kind kind, UUID stepId) {
        return switch (kind) {
            case STEP_NOT_FOUND -> new NotFoundException(new LocalizedMessage("workflow.runStep.notFound", stepId),
                    "workflow.runStep.notFound");
            case RUN_NOT_FAILED -> conflict(new LocalizedMessage("workflow.run.notFailed"));
            case RUN_NOT_RESUMABLE -> conflict(new LocalizedMessage("workflow.run.notResumable"));
            case STEP_NOT_FAILED -> conflict(new LocalizedMessage("workflow.runStep.notFailed"));
            case STEP_NOT_PENDING -> conflict(new LocalizedMessage("workflow.runStep.notPending"));
            case STEP_NOT_NEXT -> conflict(new LocalizedMessage("workflow.runStep.notNext"));
            case STEP_NOT_RETRYABLE -> conflict(new LocalizedMessage("workflow.runStep.notRetryable"));
            case ATTEMPT_LIMIT -> conflict(new LocalizedMessage("workflow.runStep.attemptLimit"));
            case RUN_NOT_FINISHED, FROM_INVALID ->
                    new IllegalStateException(kind + " is not a verdict of a step operation");
        };
    }

    private static void logRefusal(Operation operation, String outcome, UUID runId, UUID stepId, short attempt) {
        LOG.info("Run resume: op={} outcome={} runId={} stepId={} attempt={}", operation.logName, outcome, runId,
                stepId, attempt);
    }

    private RunView currentView(UUID callerId, UUID runId) {
        WorkflowRun run = workflowRunRepository.findByIdAndOwnerId(runId, callerId).orElseThrow();
        List<RunStep> steps = runStepRepository.findByRunIdOrderByStepOrderAsc(runId);
        return WorkflowMapper.toRunView(run, steps, runStepRepository.findCurrentChildren(runId), registry::isRemote,
                mediaJobs::isDownloadable, viewFacts.of(run, steps));
    }
}

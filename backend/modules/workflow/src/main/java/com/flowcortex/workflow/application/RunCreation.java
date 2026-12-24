package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RerunOf;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes a run and its pending steps and announces it, in one transaction: a member's start opens it, a step that
 * starts a child run joins the transaction its claim already holds.
 */
@Component
class RunCreation {

    /**
     * A run to create; the parent fields are null (and {@code callDepth} 0) for a run a member started, and
     * {@code requestKey} is null for a child run. {@code rerunOf} is null for a run that repeats no earlier one.
     * {@code inputValues} holds the checked answers of the workflow's input form, null when it has none, and
     * {@code title} the run's own name, null to show the workflow's.
     */
    record NewRun(UUID runId, UUID workflowId, UUID ownerId, List<WorkflowStep> steps, String input,
            String optionsJson, String stepInputJson, List<MediaAssetInput> copies, UUID parentRunId,
            UUID parentStepId, Short parentStepAttempt, short callDepth, String requestKey, RerunOf rerunOf,
            String inputValues, String title, boolean keepResult) {

        static NewRun started(UUID runId, UUID workflowId, UUID ownerId, List<WorkflowStep> steps, String input,
                String optionsJson, String stepInputJson, List<MediaAssetInput> copies, String requestKey) {
            return new NewRun(runId, workflowId, ownerId, steps, input, optionsJson, stepInputJson, copies, null,
                    null, null, (short) 0, requestKey, null, null, null, false);
        }

        NewRun repeating(RerunOf earlier) {
            return new NewRun(runId, workflowId, ownerId, steps, input, optionsJson, stepInputJson, copies,
                    parentRunId, parentStepId, parentStepAttempt, callDepth, requestKey, earlier, inputValues, title,
                    keepResult);
        }

        NewRun withInputValues(String values) {
            return new NewRun(runId, workflowId, ownerId, steps, input, optionsJson, stepInputJson, copies,
                    parentRunId, parentStepId, parentStepAttempt, callDepth, requestKey, rerunOf, values, title,
                    keepResult);
        }

        NewRun titled(String name) {
            return new NewRun(runId, workflowId, ownerId, steps, input, optionsJson, stepInputJson, copies,
                    parentRunId, parentStepId, parentStepAttempt, callDepth, requestKey, rerunOf, inputValues, name,
                    keepResult);
        }

        NewRun keepingResult(boolean keep) {
            return new NewRun(runId, workflowId, ownerId, steps, input, optionsJson, stepInputJson, copies,
                    parentRunId, parentStepId, parentStepAttempt, callDepth, requestKey, rerunOf, inputValues, title,
                    keep);
        }

        static NewRun child(UUID workflowId, UUID ownerId, List<WorkflowStep> steps, String input,
                String optionsJson, UUID parentRunId, UUID parentStepId, short parentStepAttempt, short callDepth) {
            return new NewRun(UUID.randomUUID(), workflowId, ownerId, steps, input, optionsJson, null, List.of(),
                    parentRunId, parentStepId, parentStepAttempt, callDepth, null, null, null, null, false);
        }
    }

    private final WorkflowRunRepository workflowRunRepository;
    private final RunStepRepository runStepRepository;
    private final ApplicationEventPublisher events;
    private final RunUpdates runUpdates;
    private final ObjectProvider<StepExecutorRegistry> registry;
    private final MediaJobs mediaJobs;
    private final TransactionTemplate transactionTemplate;
    private final ObjectProvider<Tracer> tracer;
    private final RunViewFactsFactory viewFacts;

    RunCreation(WorkflowRunRepository workflowRunRepository, RunStepRepository runStepRepository,
            ApplicationEventPublisher events, RunUpdates runUpdates, ObjectProvider<StepExecutorRegistry> registry,
            MediaJobs mediaJobs, TransactionTemplate transactionTemplate, ObjectProvider<Tracer> tracer,
            RunViewFactsFactory viewFacts) {
        this.viewFacts = viewFacts;
        this.workflowRunRepository = workflowRunRepository;
        this.runStepRepository = runStepRepository;
        this.events = events;
        this.runUpdates = runUpdates;
        this.registry = registry;
        this.mediaJobs = mediaJobs;
        this.transactionTemplate = transactionTemplate;
        this.tracer = tracer;
    }

    RunView create(NewRun newRun) {
        StepExecutorRegistry steps = registry.getObject();
        String traceId = CurrentTrace.idFor(tracer.getIfAvailable(() -> Tracer.NOOP));
        return transactionTemplate.execute(status -> {
            Map<String, Deque<RunStep>> earlier = deliveriesOfEarlierRun(newRun);
            WorkflowRun unsaved = toRun(newRun).withInputValues(newRun.inputValues()).withTraceId(traceId)
                    .withKeepResult(newRun.keepResult());
            unsaved.rename(newRun.title());
            WorkflowRun run = workflowRunRepository.save(unsaved);
            if (!newRun.copies().isEmpty()) {
                // A film run is given files of earlier runs, more than a member may upload for one run.
                if (FilmWorkflow.ID.equals(newRun.workflowId())) {
                    mediaJobs.bindRunSources(run.getId(), newRun.copies());
                } else {
                    mediaJobs.bindRunInputs(run.getId(), newRun.copies());
                }
            }
            List<RunStep> runSteps = new ArrayList<>();
            List<StepReferences.Step> referenceSteps = newRun.steps().stream()
                    .map(def -> new StepReferences.Step(def.getId(), def.getStepOrder(), def.getName(),
                            def.getInputRef()))
                    .toList();
            List<String> types = newRun.steps().stream().map(WorkflowStep::getType).toList();
            List<MediaJobInput> bound = newRun.copies().stream().map(MediaAssetInput::input).toList();
            for (int index = 0; index < newRun.steps().size(); index++) {
                WorkflowStep stepDef = newRun.steps().get(index);
                String stepInput = RunInputShape.forStep(newRun.workflowId(), stepDef.getConfig(),
                        steps.snapshotsUpload(types, index), newRun.stepInputJson(), bound);
                RunStep step = new RunStep(
                        UUID.randomUUID(),
                        run.getId(),
                        stepDef.getStepOrder(),
                        stepDef.getType(),
                        stepInput,
                        stepDef.getConfig(),
                        StepReferences.canonicalize(stepDef.getInputRef(), referenceSteps));
                Deque<RunStep> sameType = earlier.get(stepDef.getType());
                runSteps.add(sameType == null || sameType.isEmpty() ? step : step.repeating(sameType.poll()));
            }
            runSteps = runStepRepository.saveAll(runSteps);
            runUpdates.touched(run.getId());

            // Published within this tx; RunAdvancer's @ApplicationModuleListener only
            // fires after commit — the caller returns first.
            events.publishEvent(new WorkflowRunStartedEvent(run.getId()));
            return WorkflowMapper.toRunView(run, runSteps, List.of(), steps::isRemote, mediaJobs::isDownloadable,
                    viewFacts.of(run, runSteps));
        });
    }

    /**
     * The steps, by type and in step order, of the run this one does over again, that sent a message or called a
     * workflow that may have: the run named by {@code rerunOf}, or the last one the same calling step started.
     * shortcut: the n-th step of a type is taken for the n-th of that type, so a workflow whose steps of one type
     * were reordered between the two runs pairs them wrongly; store the definition step's id on run_step then.
     */
    private Map<String, Deque<RunStep>> deliveriesOfEarlierRun(NewRun newRun) {
        if (newRun.steps().stream().noneMatch(step -> DeliveryRepeats.mayDeliver(step.getType()))) {
            return Map.of();
        }
        Optional<UUID> earlierRun = Optional.empty();
        if (newRun.rerunOf() != null) {
            earlierRun = Optional.of(newRun.rerunOf().runId());
        } else if (newRun.parentStepId() != null) {
            earlierRun = workflowRunRepository.findLatestCalledBy(newRun.parentStepId(), newRun.workflowId());
        }
        return earlierRun.map(runStepRepository::findByRunIdOrderByStepOrderAsc).orElse(List.of()).stream()
                .filter(step -> DeliveryRepeats.mayDeliver(step.getType()))
                .collect(Collectors.groupingBy(RunStep::getType, Collectors.toCollection(ArrayDeque::new)));
    }

    private static WorkflowRun toRun(NewRun newRun) {
        if (newRun.parentRunId() == null) {
            return new WorkflowRun(newRun.runId(), newRun.workflowId(), newRun.ownerId(), newRun.input(),
                    newRun.optionsJson(), Instant.now(), newRun.requestKey())
                    .withRepeatConfirmedAt(newRun.rerunOf() == null ? null : newRun.rerunOf().repeatConfirmedAt());
        }
        return WorkflowRun.child(newRun.runId(), newRun.workflowId(), newRun.ownerId(), newRun.input(),
                newRun.optionsJson(), Instant.now(), newRun.parentRunId(), newRun.parentStepId(),
                newRun.parentStepAttempt(), newRun.callDepth());
    }
}

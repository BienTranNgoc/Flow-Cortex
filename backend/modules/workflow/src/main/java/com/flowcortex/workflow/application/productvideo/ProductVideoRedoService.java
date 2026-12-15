package com.flowcortex.workflow.application.productvideo;

import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_GENERATE_VIDEO;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_RENDER_VIDEO;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.CurrentTrace;
import com.flowcortex.workflow.application.RunStartGuards;
import com.flowcortex.workflow.application.RunUpdates;
import com.flowcortex.workflow.application.RunViewFactsFactory;
import com.flowcortex.workflow.application.StepExecutorRegistry;
import com.flowcortex.workflow.application.WorkflowMapper;
import com.flowcortex.workflow.application.WorkflowRunStartedEvent;
import com.flowcortex.workflow.domain.ProductVideoInput;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.ProductVideoInputRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class ProductVideoRedoService {

    private final WorkflowRepository workflows;
    private final WorkflowRunRepository runs;
    private final RunStepRepository runSteps;
    private final ProductVideoInputRepository productInputs;
    private final MediaJobs mediaJobs;
    private final StepExecutorRegistry registry;
    private final ApplicationEventPublisher events;
    private final RunUpdates runUpdates;
    private final TransactionTemplate transactions;
    private final RunStartGuards runStartGuards;
    private final Tracer tracer;
    private final RunViewFactsFactory viewFacts;
    private final boolean enabled;
    private final boolean workflowEnabled;

    @Autowired
    ProductVideoRedoService(WorkflowRepository workflows,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            MediaJobs mediaJobs, StepExecutorRegistry registry, ApplicationEventPublisher events,
            RunUpdates runUpdates, TransactionTemplate transactions, RunStartGuards runStartGuards,
            ObjectProvider<Tracer> tracer, RunViewFactsFactory viewFacts,
            @Value("${flowcortex.product-video.enabled:false}") boolean enabled,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled) {
        this(workflows, runs, runSteps, productInputs, mediaJobs, registry, events,
                runUpdates, transactions, runStartGuards, tracer.getIfAvailable(() -> Tracer.NOOP), viewFacts,
                enabled, workflowEnabled);
    }

    ProductVideoRedoService(WorkflowRepository workflows,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            MediaJobs mediaJobs, StepExecutorRegistry registry, ApplicationEventPublisher events,
            RunUpdates runUpdates, TransactionTemplate transactions, RunStartGuards runStartGuards,
            Tracer tracer, RunViewFactsFactory viewFacts, boolean enabled, boolean workflowEnabled) {
        this.workflows = workflows;
        this.runs = runs;
        this.runSteps = runSteps;
        this.productInputs = productInputs;
        this.mediaJobs = mediaJobs;
        this.registry = registry;
        this.events = events;
        this.runUpdates = runUpdates;
        this.transactions = transactions;
        this.runStartGuards = runStartGuards;
        this.tracer = tracer;
        this.viewFacts = viewFacts;
        this.enabled = enabled;
        this.workflowEnabled = workflowEnabled;
    }

    RunView redoSteps(UUID runId, UUID ownerId, List<Integer> requestedOrders,
            String rawSceneNote, boolean acknowledgeCost) {
        if (!enabled || !workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.productVideo.disabled"));
        }
        if (!mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
        String sceneNote = ProductVideoStepConfigSupport.normalizeOptional(rawSceneNote);
        WorkflowRun original = runs.findByIdAndOwnerId(runId, ownerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        List<RunStep> orderedSteps = runSteps.findByRunIdOrderByStepOrderAsc(runId);
        ProductVideoRedoRules.Plan plan = ProductVideoRedoRules.resolve(
                original.getWorkflowId(), original.getStatus(), orderedSteps, requestedOrders);

        workflows.findVisibleTo(original.getWorkflowId(), ownerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.productVideo.notInstalled")));
        runStartGuards.checkRunSubset(ownerId, original.getWorkflowId(), orderedSteps, plan.rerunSteps(),
                new StartContext(acknowledgeCost));

        UUID newRunId = UUID.randomUUID();
        List<MediaAssetInput> originalInputs = mediaJobs.boundRunInputs(runId);
        List<MediaAssetInput> copies;
        try {
            copies = originalInputs.isEmpty() ? List.of() : mediaJobs.copyRunInputs(newRunId, originalInputs);
        } catch (UploadRejectedException e) {
            throw new ConflictException(new LocalizedMessage("workflow.run.retry.objectGone", 0));
        }

        Map<UUID, List<MediaOutput>> reusedCopiedOutputs = new HashMap<>();
        Map<UUID, String> reusedOutputsJson = new HashMap<>();
        for (RunStep step : plan.reusedSteps()) {
            List<MediaOutput> stored = ProductVideoStepConfigSupport.parseStoredOutputs(step);
            if (stored.isEmpty()) {
                continue;
            }
            try {
                List<MediaOutput> copied = mediaJobs.copyStepOutputs(runId, newRunId, step.getStepOrder(), stored);
                reusedCopiedOutputs.put(step.getId(), copied);
                reusedOutputsJson.put(step.getId(), ProductVideoStepConfigSupport.json(copied));
            } catch (UploadRejectedException e) {
                throw new ConflictException(new LocalizedMessage("workflow.run.retry.objectGone", step.getStepOrder()));
            }
        }

        List<MediaJobInput> copiedInputs = copies.stream().map(MediaAssetInput::input).toList();
        String assetJson = ProductVideoStepConfigSupport.json(copiedInputs);
        String productAssetJson = ProductVideoStepConfigSupport.productAssetJson(copiedInputs);
        Optional<ProductVideoInput> originalProductInput = productInputs.findById(runId);
        Instant now = Instant.now();
        String traceId = CurrentTrace.idFor(tracer);

        return transactions.execute(status -> {
            WorkflowRun created = runs.save(new WorkflowRun(newRunId, original.getWorkflowId(), ownerId,
                    original.getInput(), original.getOptions(), now).withTraceId(traceId));
            originalProductInput.ifPresent(src -> productInputs.save(src.copyForRun(newRunId, sceneNote, now)));
            if (!copies.isEmpty()) {
                mediaJobs.bindRunInputs(newRunId, copies);
            }
            List<RunStep> newSteps = new ArrayList<>(orderedSteps.size());
            Map<UUID, UUID> reusedNewIds = new HashMap<>();
            for (RunStep step : orderedSteps) {
                UUID newStepId = UUID.randomUUID();
                if (!plan.rerunOrders().contains((int) step.getStepOrder())) {
                    reusedNewIds.put(step.getId(), newStepId);
                    newSteps.add(RunStep.reused(newStepId, newRunId, step.getStepOrder(), step.getType(),
                            step.getInput(), step.getConfig(), step.getInputRef(), step.getOutput(),
                            reusedOutputsJson.get(step.getId()), step.getStartedAt(), step.getFinishedAt(),
                            step.getEditedOutput(), step.getEditedAt(), step.getEditDiffPct(),
                            step.getEditedOutput() == null ? 0 : 1));
                } else {
                    String storedInput = null;
                    if (registry.snapshotsRunInputs(step.getType())
                            || ProductVideoStepConfigSupport.namesReferenceImage(step.getConfig())) {
                        storedInput = STEP_RENDER_VIDEO.equals(step.getType()) ? productAssetJson : assetJson;
                    }
                    String stepConfig = step.getConfig();
                    if (sceneNote != null && STEP_GENERATE_VIDEO.equals(step.getType())) {
                        stepConfig = ProductVideoStepConfigSupport.withPromptSuffix(stepConfig, sceneNote);
                    }
                    newSteps.add(new RunStep(newStepId, newRunId, step.getStepOrder(), step.getType(),
                            storedInput, stepConfig, step.getInputRef()));
                }
            }
            List<RunStep> saved = runSteps.saveAll(newSteps);
            for (RunStep step : plan.reusedSteps()) {
                List<MediaOutput> copied = reusedCopiedOutputs.get(step.getId());
                if (copied != null && registry.isRemote(step.getType())) {
                    mediaJobs.registerOutputs(ownerId, newRunId, reusedNewIds.get(step.getId()),
                            step.getStepOrder(), (short) 1, copied);
                }
            }
            runUpdates.touched(newRunId);
            events.publishEvent(new WorkflowRunStartedEvent(newRunId));
            return WorkflowMapper.toRunView(created, saved, List.of(), registry::isRemote, mediaJobs::isDownloadable,
                    viewFacts.of(created, saved));
        });
    }
}

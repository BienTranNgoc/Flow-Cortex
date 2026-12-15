package com.flowcortex.workflow.application.productvideo;

import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_GENERATE_KEYFRAME;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_LIPSYNC_VIDEO;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_RENDER_VIDEO;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.TEMPLATE_MC;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.ProductVideoDraft;
import com.flowcortex.workflow.api.ProductVideoRuns;
import com.flowcortex.workflow.api.ProductVideoWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.CurrentTrace;
import com.flowcortex.workflow.application.ReviewSettings;
import com.flowcortex.workflow.application.RunRequestKeys;
import com.flowcortex.workflow.application.RunStartGuards;
import com.flowcortex.workflow.application.RunUpdates;
import com.flowcortex.workflow.application.RunViewFactsFactory;
import com.flowcortex.workflow.application.StepExecutorRegistry;
import com.flowcortex.workflow.application.WorkflowMapper;
import com.flowcortex.workflow.application.WorkflowRunStartedEvent;
import com.flowcortex.workflow.domain.ProductVideoInput;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.ProductVideoInputRepository;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Starts the seeded Product Video workflow with an immutable product/asset snapshot. */
@Service
public class ProductVideoService implements ProductVideoRuns {

    private final WorkflowRepository workflows;
    private final WorkflowStepRepository workflowSteps;
    private final WorkflowRunRepository runs;
    private final RunStepRepository runSteps;
    private final ProductVideoInputRepository productInputs;
    private final ProductVideoPresetCatalog presetCatalog;
    private final MediaJobs mediaJobs;
    private final StepExecutorRegistry registry;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final RunStartGuards runStartGuards;
    private final ProductVideoReviewActions reviewActions;
    private final ProductVideoRedoService redoService;
    private final boolean enabled;
    private final boolean workflowEnabled;
    private final boolean mcEnabled;
    private final RunUpdates runUpdates;
    private final Tracer tracer;
    private final RunViewFactsFactory viewFacts;

    @Autowired
    ProductVideoService(WorkflowRepository workflows, WorkflowStepRepository workflowSteps,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            ProductVideoPresetCatalog presetCatalog, MediaJobs mediaJobs, StepExecutorRegistry registry,
            ApplicationEventPublisher events, RunUpdates runUpdates, TransactionTemplate transactions,
            RunStartGuards runStartGuards, ProductVideoReviewActions reviewActions,
            ProductVideoRedoService redoService, ObjectProvider<Tracer> tracer, RunViewFactsFactory viewFacts,
            @Value("${flowcortex.product-video.enabled:false}") boolean enabled,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled,
            @Value("${flowcortex.product-video.mc-enabled:false}") boolean mcEnabled) {
        this(workflows, workflowSteps, runs, runSteps, productInputs, presetCatalog, mediaJobs,
                registry, events, runUpdates, transactions, runStartGuards, reviewActions, redoService,
                tracer.getIfAvailable(() -> Tracer.NOOP), viewFacts, enabled, workflowEnabled, mcEnabled);
    }

    ProductVideoService(WorkflowRepository workflows, WorkflowStepRepository workflowSteps,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            MediaJobs mediaJobs, StepExecutorRegistry registry, ApplicationEventPublisher events,
            RunUpdates runUpdates, TransactionTemplate transactions, RunStartGuards runStartGuards, Tracer tracer,
            RunViewFactsFactory viewFacts, boolean enabled, boolean workflowEnabled) {
        this(workflows, workflowSteps, runs, runSteps, productInputs, null,
                new ProductVideoPresetCatalog(false, workflowSteps), mediaJobs, registry, events, runUpdates,
                transactions, runStartGuards, tracer, viewFacts, enabled, workflowEnabled, false);
    }

    ProductVideoService(WorkflowRepository workflows, WorkflowStepRepository workflowSteps,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            MediaJobs mediaJobs, StepExecutorRegistry registry, ApplicationEventPublisher events,
            RunUpdates runUpdates, TransactionTemplate transactions, RunStartGuards runStartGuards, Tracer tracer,
            RunViewFactsFactory viewFacts, boolean enabled, boolean workflowEnabled, boolean mcEnabled) {
        this(workflows, workflowSteps, runs, runSteps, productInputs, null,
                new ProductVideoPresetCatalog(mcEnabled, workflowSteps), mediaJobs, registry, events, runUpdates,
                transactions, runStartGuards, tracer, viewFacts, enabled, workflowEnabled, mcEnabled);
    }

    ProductVideoService(WorkflowRepository workflows, WorkflowStepRepository workflowSteps,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            ReviewTaskRepository reviewTasks, ProductVideoPresetCatalog presetCatalog,
            MediaJobs mediaJobs, StepExecutorRegistry registry, ApplicationEventPublisher events,
            RunUpdates runUpdates, TransactionTemplate transactions, RunStartGuards runStartGuards, Tracer tracer,
            RunViewFactsFactory viewFacts, boolean enabled, boolean workflowEnabled, boolean mcEnabled) {
        this(workflows, workflowSteps, runs, runSteps, productInputs, reviewTasks, presetCatalog,
                mediaJobs, registry, events, runUpdates, transactions, runStartGuards, tracer, viewFacts,
                new ReviewSettings(Duration.ofDays(7), false), enabled, workflowEnabled, mcEnabled);
    }

    ProductVideoService(WorkflowRepository workflows, WorkflowStepRepository workflowSteps,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            ReviewTaskRepository reviewTasks, ProductVideoPresetCatalog presetCatalog,
            MediaJobs mediaJobs, StepExecutorRegistry registry, ApplicationEventPublisher events,
            RunUpdates runUpdates, TransactionTemplate transactions, RunStartGuards runStartGuards, Tracer tracer,
            RunViewFactsFactory viewFacts, ReviewSettings reviewSettings, boolean enabled, boolean workflowEnabled, boolean mcEnabled) {
        this(workflows, workflowSteps, runs, runSteps, productInputs, presetCatalog, mediaJobs, registry,
                events, runUpdates, transactions, runStartGuards,
                new ProductVideoReviewActions(workflowSteps, runs, runSteps, reviewTasks, presetCatalog,
                        mediaJobs, registry, events, runUpdates, transactions, runStartGuards,
                        viewFacts, reviewSettings, enabled, workflowEnabled),
                new ProductVideoRedoService(workflows, runs, runSteps, productInputs,
                        mediaJobs, registry, events, runUpdates, transactions, runStartGuards,
                        tracer, viewFacts, enabled, workflowEnabled),
                tracer, viewFacts, enabled, workflowEnabled, mcEnabled);
    }

    private ProductVideoService(WorkflowRepository workflows, WorkflowStepRepository workflowSteps,
            WorkflowRunRepository runs, RunStepRepository runSteps, ProductVideoInputRepository productInputs,
            ProductVideoPresetCatalog presetCatalog, MediaJobs mediaJobs, StepExecutorRegistry registry,
            ApplicationEventPublisher events, RunUpdates runUpdates, TransactionTemplate transactions,
            RunStartGuards runStartGuards, ProductVideoReviewActions reviewActions,
            ProductVideoRedoService redoService, Tracer tracer, RunViewFactsFactory viewFacts,
            boolean enabled, boolean workflowEnabled, boolean mcEnabled) {
        this.tracer = tracer;
        this.viewFacts = viewFacts;
        this.runUpdates = runUpdates;
        this.workflows = workflows;
        this.workflowSteps = workflowSteps;
        this.runs = runs;
        this.runSteps = runSteps;
        this.productInputs = productInputs;
        this.presetCatalog = presetCatalog;
        this.mediaJobs = mediaJobs;
        this.registry = registry;
        this.events = events;
        this.transactions = transactions;
        this.runStartGuards = runStartGuards;
        this.reviewActions = reviewActions;
        this.redoService = redoService;
        this.enabled = enabled;
        this.workflowEnabled = workflowEnabled;
        this.mcEnabled = mcEnabled;
    }

    public RunView start(UUID ownerId, ProductVideoDraft draft, List<UUID> uploadIds) {
        return start(ownerId, draft, uploadIds, false);
    }

    public RunView start(UUID ownerId, ProductVideoDraft draft, List<UUID> uploadIds, boolean acknowledgeCost) {
        return startRun(ownerId, draft, uploadIds, null, null, acknowledgeCost, null);
    }

    @Override
    public RunView start(UUID ownerId, ProductVideoDraft draft, List<UUID> uploadIds, boolean acknowledgeCost,
            String requestKey) {
        return start(ownerId, draft, uploadIds, null, null, acknowledgeCost, requestKey);
    }

    public RunView start(UUID ownerId, ProductVideoDraft draft, List<UUID> uploadIds,
            UUID mcUploadId, UUID backgroundUploadId, boolean acknowledgeCost, String requestKey) {
        ProductVideoDraft validated = ProductVideoDraft.of(draft.productName(), draft.description(), draft.cta(),
                draft.price(), draft.promotion(), draft.aspectRatio(), draft.templateId(), draft.voiceGender(),
                draft.mcPresetId(), draft.backgroundPresetId(), draft.sceneNote(), draft.audioMode());
        ProductVideoDraft.requireUploads(uploadIds);
        return startRun(ownerId, validated, uploadIds, mcUploadId, backgroundUploadId, acknowledgeCost, requestKey);
    }

    public RunView regenerateKeyframe(UUID runId, UUID ownerId, String rawBackgroundPresetId,
            String rawSceneNote, boolean acknowledgeCost) {
        return reviewActions.regenerateKeyframe(runId, ownerId, rawBackgroundPresetId, rawSceneNote, acknowledgeCost);
    }

    public RunView reopenScriptReview(UUID runId, UUID ownerId) {
        return reviewActions.reopenScriptReview(runId, ownerId);
    }

    public RunView redoSteps(UUID runId, UUID ownerId, List<Integer> requestedOrders,
            String rawSceneNote, boolean acknowledgeCost) {
        return redoService.redoSteps(runId, ownerId, requestedOrders, rawSceneNote, acknowledgeCost);
    }

    private RunView startRun(UUID ownerId, ProductVideoDraft draft, List<UUID> uploadIds,
            UUID mcUploadId, UUID backgroundUploadId, boolean acknowledgeCost, String requestKey) {
        if (!enabled || !workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.productVideo.disabled"));
        }
        if (!mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
        boolean isMc = TEMPLATE_MC.equals(draft.templateId());
        if (isMc && !mcEnabled) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.productVideo.mcDisabled"));
        }
        if (isMc && mcUploadId == null && draft.mcPresetId() == null) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.productVideo.mcRequired"));
        }
        if (draft.mcPresetId() != null && !presetCatalog.isValidMcPreset(draft.mcPresetId())) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.productVideo.invalidPreset"));
        }
        if (draft.backgroundPresetId() != null && !presetCatalog.isValidBackgroundPreset(draft.backgroundPresetId())) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.productVideo.invalidPreset"));
        }
        UUID targetWorkflowId = isMc ? ProductVideoWorkflow.MC_ID : ProductVideoWorkflow.ID;
        Workflow workflow = workflows.findVisibleTo(targetWorkflowId, ownerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.productVideo.notInstalled")));
        // A retried start answers with its run before any cost guard or object copy runs again.
        Optional<RunView> started = RunRequestKeys.existing(runs, runSteps, registry, mediaJobs::isDownloadable,
                viewFacts, ownerId, requestKey);
        if (started.isPresent()) {
            return started.get();
        }
        return RunRequestKeys.orWinner(
                () -> startNew(ownerId, workflow, draft, uploadIds, mcUploadId, backgroundUploadId,
                        acknowledgeCost, requestKey),
                runs, runSteps, registry, mediaJobs::isDownloadable, viewFacts, ownerId, requestKey);
    }

    private RunView startNew(UUID ownerId, Workflow workflow, ProductVideoDraft draft, List<UUID> uploadIds,
            UUID mcUploadId, UUID backgroundUploadId, boolean acknowledgeCost, String requestKey) {
        UUID targetWorkflowId = workflow.getId();
        List<WorkflowStep> definitions = workflowSteps.findByWorkflowIdOrderByStepOrderAsc(targetWorkflowId);
        if (TEMPLATE_MC.equals(draft.templateId()) && !hasMcSteps(definitions)) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.productVideo.mcNotConfigured"));
        }
        runStartGuards.check(ownerId, targetWorkflowId, definitions, new StartContext(acknowledgeCost));
        List<MediaAssetInput> assets = new ArrayList<>(
                mediaJobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, uploadIds));
        if (mcUploadId != null) {
            assets.add(ProductVideoStepConfigSupport.rekeyAsset(mediaJobs.resolveImageUploads(
                    UploadPurpose.RUN_INPUT, ownerId, List.of(mcUploadId)).getFirst(), "mc"));
        }
        if (backgroundUploadId != null) {
            assets.add(ProductVideoStepConfigSupport.rekeyAsset(mediaJobs.resolveImageUploads(
                    UploadPurpose.RUN_INPUT, ownerId, List.of(backgroundUploadId)).getFirst(), "background"));
        }
        String productJson = ProductVideoStepConfigSupport.productJson(draft);
        // Copied before the run's transaction opens, so no database transaction waits on the object store.
        UUID runId = UUID.randomUUID();
        List<MediaAssetInput> copies = mediaJobs.copyRunInputs(runId, assets);
        List<StagedPresetImage> stagedPresets = new ArrayList<>();
        if (mcUploadId == null && draft.mcPresetId() != null) {
            byte[] mcBytes = presetCatalog.loadPresetImage("mc", draft.mcPresetId());
            stagedPresets.add(new StagedPresetImage(
                    mediaJobs.putRunInputImageObject(runId, "mc", mcBytes), mcBytes.length));
        }
        if (backgroundUploadId == null && draft.backgroundPresetId() != null) {
            byte[] bgBytes = presetCatalog.loadPresetImage("backgrounds", draft.backgroundPresetId());
            stagedPresets.add(new StagedPresetImage(
                    mediaJobs.putRunInputImageObject(runId, "background", bgBytes), bgBytes.length));
        }
        List<MediaJobInput> allInputs = new ArrayList<>(copies.stream().map(MediaAssetInput::input).toList());
        stagedPresets.forEach(p -> allInputs.add(p.input()));
        String assetJson = ProductVideoStepConfigSupport.json(allInputs);
        String productAssetJson = ProductVideoStepConfigSupport.productAssetJson(allInputs);
        Instant now = Instant.now();
        String traceId = CurrentTrace.idFor(tracer);

        return transactions.execute(status -> {
            WorkflowRun run = runs.save(new WorkflowRun(runId, targetWorkflowId, ownerId, productJson, null,
                    now, requestKey).withTraceId(traceId));
            productInputs.save(new ProductVideoInput(run.getId(), draft.productName(), draft.description(),
                    draft.cta(), draft.price(), draft.promotion(), draft.aspectRatio(),
                    draft.templateId(), 1, draft.voiceGender() != null ? draft.voiceGender() : "male",
                    draft.mcPresetId(), draft.backgroundPresetId(), draft.sceneNote(), now));
            mediaJobs.bindRunInputs(run.getId(), copies);
            for (StagedPresetImage preset : stagedPresets) {
                mediaJobs.replaceRunInputBinding(run.getId(), ownerId, preset.input(), preset.bytes());
            }
            List<RunStep> steps = new ArrayList<>();
            for (WorkflowStep definition : definitions) {
                String storedInput = null;
                if (registry.snapshotsRunInputs(definition.getType())
                        || ProductVideoStepConfigSupport.namesReferenceImage(definition.getConfig())) {
                    storedInput = STEP_RENDER_VIDEO.equals(definition.getType()) ? productAssetJson : assetJson;
                }
                String stepConfig = ProductVideoStepConfigSupport.enrichStepConfig(
                        definition.getType(), definition.getConfig(), draft);
                steps.add(new RunStep(UUID.randomUUID(), run.getId(), definition.getStepOrder(),
                        definition.getType(), storedInput, stepConfig, definition.getInputRef()));
            }
            steps = runSteps.saveAll(steps);
            runUpdates.touched(run.getId());
            events.publishEvent(new WorkflowRunStartedEvent(run.getId()));
            return WorkflowMapper.toRunView(run, steps, List.of(), registry::isRemote, mediaJobs::isDownloadable,
                    viewFacts.of(run, steps));
        });
    }

    private record StagedPresetImage(MediaJobInput input, long bytes) {
    }

    static boolean hasMcSteps(List<WorkflowStep> definitions) {
        boolean hasKeyframe = false;
        boolean hasLipsync = false;
        for (WorkflowStep step : definitions) {
            if (STEP_GENERATE_KEYFRAME.equals(step.getType())) {
                hasKeyframe = true;
            } else if (STEP_LIPSYNC_VIDEO.equals(step.getType())) {
                hasLipsync = true;
            }
        }
        return hasKeyframe && hasLipsync;
    }
}

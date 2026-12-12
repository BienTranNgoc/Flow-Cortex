package com.flowcortex.workflow.application.productvideo;

import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_GENERATE_KEYFRAME;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_GENERATE_SPEECH;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_GENERATE_VIDEO;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.STEP_LIPSYNC_VIDEO;
import static com.flowcortex.workflow.application.productvideo.ProductVideoStepConfigSupport.TEMPLATE_MC;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.ProductVideoWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.HumanSteps;
import com.flowcortex.workflow.application.ReviewSettings;
import com.flowcortex.workflow.application.RunStartGuards;
import com.flowcortex.workflow.application.RunUpdates;
import com.flowcortex.workflow.application.RunViewFactsFactory;
import com.flowcortex.workflow.application.StepExecutorRegistry;
import com.flowcortex.workflow.application.WorkflowMapper;
import com.flowcortex.workflow.application.WorkflowRunStartedEvent;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.ReviewTaskStatus;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class ProductVideoReviewActions {

    private final WorkflowStepRepository workflowSteps;
    private final WorkflowRunRepository runs;
    private final RunStepRepository runSteps;
    private final ReviewTaskRepository reviewTasks;
    private final ProductVideoPresetCatalog presetCatalog;
    private final MediaJobs mediaJobs;
    private final StepExecutorRegistry registry;
    private final ApplicationEventPublisher events;
    private final RunUpdates runUpdates;
    private final TransactionTemplate transactions;
    private final RunStartGuards runStartGuards;
    private final RunViewFactsFactory viewFacts;
    private final ReviewSettings reviewSettings;
    private final boolean enabled;
    private final boolean workflowEnabled;

    @Autowired
    ProductVideoReviewActions(WorkflowStepRepository workflowSteps, WorkflowRunRepository runs,
            RunStepRepository runSteps, ReviewTaskRepository reviewTasks,
            ProductVideoPresetCatalog presetCatalog, MediaJobs mediaJobs, StepExecutorRegistry registry,
            ApplicationEventPublisher events, RunUpdates runUpdates, TransactionTemplate transactions,
            RunStartGuards runStartGuards, RunViewFactsFactory viewFacts, ReviewSettings reviewSettings,
            @Value("${flowcortex.product-video.enabled:false}") boolean enabled,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled) {
        this.workflowSteps = workflowSteps;
        this.runs = runs;
        this.runSteps = runSteps;
        this.reviewTasks = reviewTasks;
        this.presetCatalog = presetCatalog;
        this.mediaJobs = mediaJobs;
        this.registry = registry;
        this.events = events;
        this.runUpdates = runUpdates;
        this.transactions = transactions;
        this.runStartGuards = runStartGuards;
        this.viewFacts = viewFacts;
        this.reviewSettings = reviewSettings;
        this.enabled = enabled;
        this.workflowEnabled = workflowEnabled;
    }

    RunView regenerateKeyframe(UUID runId, UUID ownerId, String rawBackgroundPresetId,
            String rawSceneNote, boolean acknowledgeCost) {
        if (!enabled || !workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.productVideo.disabled"));
        }
        if (!mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
        String backgroundPresetId = ProductVideoStepConfigSupport.normalizeOptional(rawBackgroundPresetId);
        String sceneNote = ProductVideoStepConfigSupport.normalizeOptional(rawSceneNote);
        if (backgroundPresetId != null && !presetCatalog.isValidBackgroundPreset(backgroundPresetId)) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.productVideo.invalidPreset"));
        }

        WorkflowRun initialRun = runs.findByIdAndOwnerId(runId, ownerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        KeyframeReviewContext ctx = requireKeyframeReviewContext(initialRun);

        List<WorkflowStep> definitions = workflowSteps.findByWorkflowIdOrderByStepOrderAsc(initialRun.getWorkflowId());
        WorkflowStep keyframeDef = definitions.stream()
                .filter(d -> d.getStepOrder() == ctx.keyframeStep().getStepOrder())
                .findFirst()
                .orElseThrow(() -> new ConflictException(
                        new LocalizedMessage("workflow.productVideo.keyframeReviewNotPending")));
        runStartGuards.checkSingleStep(ownerId, initialRun.getWorkflowId(), definitions, keyframeDef,
                new StartContext(acknowledgeCost));

        int nextAttempt = ctx.keyframeStep().getAttempt() + 1;
        UUID initialTaskId = ctx.pendingTask().getId();
        MediaJobInput uploadedBackground = null;
        long uploadedBackgroundBytes = 0L;
        if (backgroundPresetId != null) {
            byte[] bgBytes = presetCatalog.loadPresetImage("backgrounds", backgroundPresetId);
            uploadedBackground = mediaJobs.putRunInputImageObject(runId, "background", nextAttempt, bgBytes);
            uploadedBackgroundBytes = bgBytes.length;
        }
        MediaJobInput storedBackground = uploadedBackground;
        long storedBackgroundBytes = uploadedBackgroundBytes;

        return transactions.execute(status -> {
            runs.lockById(runId);
            WorkflowRun run = runs.findByIdAndOwnerId(runId, ownerId)
                    .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
            KeyframeReviewContext locked = requireKeyframeReviewContext(run);
            if (!locked.pendingTask().getId().equals(initialTaskId)) {
                throw new ConflictException(new LocalizedMessage("workflow.productVideo.keyframeReviewNotPending"));
            }

            if (storedBackground != null) {
                mediaJobs.replaceRunInputBinding(runId, ownerId, storedBackground, storedBackgroundBytes);
            }

            reviewTasks.delete(locked.pendingTask());
            reviewTasks.flush();

            String updatedConfig = ProductVideoStepConfigSupport.mergeKeyframePayloadDefaults(
                    locked.keyframeStep().getConfig(), backgroundPresetId, sceneNote);
            List<MediaJobInput> restoredInputs = restoreRunInputs(runId, storedBackground);
            String updatedInput = ProductVideoStepConfigSupport.json(restoredInputs);
            locked.keyframeStep().resetForRegeneration(updatedConfig, updatedInput);
            run.resume();

            runSteps.save(locked.keyframeStep());
            if (storedBackground != null) {
                for (RunStep step : locked.allSteps()) {
                    if (step.getStatus() == RunStepStatus.PENDING && STEP_GENERATE_VIDEO.equals(step.getType())
                            && step.getInput() != null) {
                        step.replacePendingInput(updatedInput);
                        runSteps.save(step);
                    }
                }
            }
            runs.save(run);
            runUpdates.touched(runId);
            events.publishEvent(new WorkflowRunStartedEvent(runId));
            return WorkflowMapper.toRunView(run, locked.allSteps(), List.of(),
                    registry::isRemote, mediaJobs::isDownloadable, viewFacts.of(run, locked.allSteps()));
        });
    }

    RunView reopenScriptReview(UUID runId, UUID ownerId) {
        if (!enabled || !workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.productVideo.disabled"));
        }
        return transactions.execute(status -> {
            runs.lockById(runId);
            WorkflowRun run = runs.findByIdAndOwnerId(runId, ownerId)
                    .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
            if (!ProductVideoWorkflow.isProductVideo(run.getWorkflowId())) {
                throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                        new LocalizedMessage("workflow.productVideo.redoNotSupported"));
            }
            if (run.getStatus() != RunStatus.ERROR) {
                throw new ConflictException(new LocalizedMessage("workflow.productVideo.reopenNotAllowed"));
            }
            List<RunStep> allSteps = runSteps.findByRunIdOrderByStepOrderAsc(runId);
            RunStep speechStep = allSteps.stream()
                    .filter(s -> STEP_GENERATE_SPEECH.equals(s.getType()) && s.getStatus() == RunStepStatus.ERROR)
                    .findFirst()
                    .orElseThrow(() -> new ConflictException(
                            new LocalizedMessage("workflow.productVideo.reopenNotAllowed")));
            String code = speechStep.getErrorCode();
            if (!"speech_too_long".equals(code) && !"provider_request_failed".equals(code)) {
                throw new ConflictException(new LocalizedMessage("workflow.productVideo.reopenNotAllowed"));
            }
            boolean hasExpensiveCompleted = allSteps.stream().anyMatch(s ->
                    s.getStatus() == RunStepStatus.COMPLETED
                            && (STEP_GENERATE_KEYFRAME.equals(s.getType())
                                    || STEP_GENERATE_VIDEO.equals(s.getType())
                                    || STEP_LIPSYNC_VIDEO.equals(s.getType())));
            if (hasExpensiveCompleted) {
                throw new ConflictException(new LocalizedMessage("workflow.productVideo.reopenNotAllowed"));
            }
            RunStep checkpointStep = allSteps.stream()
                    .filter(s -> s.getStepOrder() == 2 && HumanSteps.APPROVAL_CHECKPOINT.equals(s.getType()))
                    .findFirst()
                    .orElseThrow(() -> new ConflictException(
                            new LocalizedMessage("workflow.productVideo.reopenNotAllowed")));
            ReviewTask scriptTask = reviewTasks.findByRunStepId(checkpointStep.getId())
                    .filter(t -> t.getStatus() == ReviewTaskStatus.APPROVED)
                    .orElseThrow(() -> new ConflictException(
                            new LocalizedMessage("workflow.productVideo.reopenNotAllowed")));

            Instant now = Instant.now();
            scriptTask.reopen(now.plus(reviewSettings.expireAfter()));
            reviewTasks.save(scriptTask);

            boolean isMcRun = ProductVideoWorkflow.MC_ID.equals(run.getWorkflowId());
            for (RunStep step : allSteps) {
                if (step.getStepOrder() >= checkpointStep.getStepOrder()
                        && (step.getStatus() == RunStepStatus.COMPLETED
                                || step.getStatus() == RunStepStatus.ERROR)) {
                    String updatedConfig = (isMcRun && STEP_GENERATE_SPEECH.equals(step.getType()))
                            ? ProductVideoStepConfigSupport.mergePayloadDefaults(
                                    step.getConfig(), Map.of("templateId", TEMPLATE_MC))
                            : null;
                    step.resetToPendingForReopen(updatedConfig);
                    runSteps.save(step);
                }
            }
            if (!run.reopenWaitingApproval()) {
                throw new ConflictException(new LocalizedMessage("workflow.productVideo.reopenNotAllowed"));
            }
            runs.save(run);
            runUpdates.touched(runId);
            return WorkflowMapper.toRunView(run, allSteps, List.of(),
                    registry::isRemote, mediaJobs::isDownloadable, viewFacts.of(run, allSteps));
        });
    }

    private record KeyframeReviewContext(List<RunStep> allSteps, RunStep keyframeStep, RunStep checkpointStep,
            ReviewTask pendingTask) {
    }

    private KeyframeReviewContext requireKeyframeReviewContext(WorkflowRun run) {
        if (run.getStatus() != RunStatus.WAITING_APPROVAL || reviewTasks == null) {
            throw new ConflictException(new LocalizedMessage("workflow.productVideo.keyframeReviewNotPending"));
        }
        List<RunStep> steps = runSteps.findByRunIdOrderByStepOrderAsc(run.getId());
        RunStep checkpointStep = steps.stream()
                .filter(s -> HumanSteps.APPROVAL_CHECKPOINT.equals(s.getType())
                        && s.getStatus() == RunStepStatus.PENDING
                        && ProductVideoStepConfigSupport.isKeyframeReviewConfig(s.getConfig()))
                .findFirst()
                .orElseThrow(() -> new ConflictException(
                        new LocalizedMessage("workflow.productVideo.keyframeReviewNotPending")));
        RunStep keyframeStep = steps.stream()
                .filter(s -> s.getStepOrder() == checkpointStep.getStepOrder() - 1
                        && STEP_GENERATE_KEYFRAME.equals(s.getType())
                        && s.getStatus() == RunStepStatus.COMPLETED)
                .findFirst()
                .orElseThrow(() -> new ConflictException(
                        new LocalizedMessage("workflow.productVideo.keyframeReviewNotPending")));
        ReviewTask pendingTask = reviewTasks.findByRunStepId(checkpointStep.getId())
                .filter(t -> t.getStatus() == ReviewTaskStatus.PENDING)
                .orElseThrow(() -> new ConflictException(
                        new LocalizedMessage("workflow.productVideo.keyframeReviewNotPending")));
        return new KeyframeReviewContext(steps, keyframeStep, checkpointStep, pendingTask);
    }

    private List<MediaJobInput> restoreRunInputs(UUID runId, MediaJobInput storedBackground) {
        List<MediaJobInput> entries = new ArrayList<>();
        for (MediaAssetInput bound : mediaJobs.boundRunInputs(runId)) {
            MediaJobInput input = bound.input();
            if (storedBackground != null && storedBackground.key().equals(input.key())) {
                continue;
            }
            entries.add(input);
        }
        if (storedBackground != null) {
            entries.add(storedBackground);
        }
        return entries;
    }
}

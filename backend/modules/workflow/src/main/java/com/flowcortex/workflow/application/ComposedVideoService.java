package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Prices and starts composed videos. The quote and the start price the same compiled steps with {@link StepPricer},
 * the pricing the run start credit check uses.
 */
@Service
class ComposedVideoService implements ComposedVideos {

    static final String CODE_PRICE_CHANGED = "COMPOSED_VIDEO_PRICE_CHANGED";

    private final WorkflowRunRepository runs;
    private final RunStepRepository runSteps;
    private final StepExecutorRegistry registry;
    private final MediaJobs mediaJobs;
    private final RunViewFactsFactory viewFacts;
    private final RunStartGuards runStartGuards;
    private final RunCreation runCreation;
    private final StepPricer pricer;
    private final boolean enabled;
    private final boolean workflowEnabled;
    private final String imageModel;

    ComposedVideoService(WorkflowRunRepository runs, RunStepRepository runSteps, StepExecutorRegistry registry,
            MediaJobs mediaJobs, RunViewFactsFactory viewFacts, RunStartGuards runStartGuards,
            RunCreation runCreation, StepPricer pricer,
            @Value("${flowcortex.composed-video.enabled:false}") boolean enabled,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled,
            @Value("${flowcortex.composed-video.image-model:nano-banana-2-lite}") String imageModel) {
        if (enabled && !drawsVertical(imageModel)) {
            throw new IllegalStateException("flowcortex.composed-video.image-model must name an image model that draws "
                    + ComposedVideoCompiler.ASPECT_RATIO + ", not '" + imageModel + "'");
        }
        this.runs = runs;
        this.runSteps = runSteps;
        this.registry = registry;
        this.mediaJobs = mediaJobs;
        this.viewFacts = viewFacts;
        this.runStartGuards = runStartGuards;
        this.runCreation = runCreation;
        this.pricer = pricer;
        this.enabled = enabled;
        this.workflowEnabled = workflowEnabled;
        this.imageModel = imageModel;
    }

    private static boolean drawsVertical(String model) {
        return ImageModelFacts.forModel(model)
                .flatMap(ImageModelFacts::aspectRatio)
                .map(choice -> choice.values().contains(ComposedVideoCompiler.ASPECT_RATIO))
                .orElse(false);
    }

    @Override
    public WorkflowEstimateView quote(UUID ownerId, ComposedVideoPlan plan) {
        ComposedVideoPlan checked = validated(plan);
        requireAvailable();
        return price(ComposedVideoCompiler.compile(checked, imageModel));
    }

    // Not @Transactional: the uploads are copied before the run's own transaction opens.
    @Override
    public RunView start(UUID ownerId, ComposedVideoPlan plan, long agreedCredits, boolean acknowledgeCost,
            String requestKey) {
        ComposedVideoPlan checked = validated(plan);
        requireAvailable();
        // A retried start answers with its run before any cost guard or object copy runs again.
        Optional<RunView> started = RunRequestKeys.existing(runs, runSteps, registry, mediaJobs::isDownloadable,
                viewFacts, ownerId, requestKey);
        if (started.isPresent()) {
            return started.get();
        }
        try {
            return RunRequestKeys.orWinner(
                    () -> startNew(ownerId, checked, agreedCredits, acknowledgeCost, requestKey),
                    runs, runSteps, registry, mediaJobs::isDownloadable, viewFacts, ownerId, requestKey);
        } catch (InsufficientCreditsException e) {
            // The other press of a double press may have started, and been charged, since the lookup above.
            return RunRequestKeys.existing(runs, runSteps, registry, mediaJobs::isDownloadable, viewFacts, ownerId,
                    requestKey).orElseThrow(() -> e);
        }
    }

    private RunView startNew(UUID ownerId, ComposedVideoPlan plan, long agreedCredits, boolean acknowledgeCost,
            String requestKey) {
        List<WorkflowStep> steps = ComposedVideoCompiler.compile(plan, imageModel);
        WorkflowEstimateView quote = price(steps);
        if (!quote.complete() || quote.totalCredits() != agreedCredits) {
            throw new ConflictException(new LocalizedMessage("workflow.composedVideo.priceChanged"),
                    CODE_PRICE_CHANGED);
        }
        Optional<StepExecutor> unavailable = registry.firstUnavailable(
                steps.stream().map(WorkflowStep::getType).toList());
        if (unavailable.isPresent()) {
            throw unavailable.get().unavailableRefusal();
        }
        runStartGuards.check(ownerId, ComposedVideoWorkflow.ID, steps, new StartContext(acknowledgeCost));
        UUID runId = UUID.randomUUID();
        List<UUID> uploadIds = ComposedVideoCompiler.uploadIds(plan);
        List<MediaAssetInput> copies = uploadIds.isEmpty() ? List.of() : mediaJobs.copyRunInputs(runId,
                mediaJobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, uploadIds));
        return runCreation.create(RunCreation.NewRun
                .started(runId, ComposedVideoWorkflow.ID, ownerId, steps,
                        ComposedVideoCompiler.runInput(plan, UUID.randomUUID()), null, null, copies, requestKey)
                .titled(plan.title()));
    }

    private static ComposedVideoPlan validated(ComposedVideoPlan plan) {
        return ComposedVideoPlan.of(plan.title(), plan.audio(), plan.scenes());
    }

    private WorkflowEstimateView price(List<WorkflowStep> steps) {
        return EstimateBreakdown.of(steps.stream().map(EstimateBreakdown.Item::of).toList(), pricer,
                pricer::typePrices);
    }

    @Override
    public boolean available() {
        return enabled && workflowEnabled && mediaJobs.isEnabled();
    }

    private void requireAvailable() {
        if (available()) {
            return;
        }
        if (!enabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.composedVideo.disabled"));
        }
        if (!workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.disabled"));
        }
        throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
    }
}

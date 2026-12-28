package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Prices, starts and reads system runs. The quote and the start price the same steps with {@link StepPricer}, the
 * pricing the run start credit check uses.
 */
@Service
class SystemRunService implements SystemRuns {

    static final String CODE_PRICE_CHANGED = "SYSTEM_RUN_PRICE_CHANGED";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WorkflowRunRepository runs;
    private final RunStepRepository runSteps;
    private final StepExecutorRegistry registry;
    private final MediaJobs mediaJobs;
    private final RunViewFactsFactory viewFacts;
    private final RunStartGuards runStartGuards;
    private final RunCreation runCreation;
    private final StepPricer pricer;
    private final CreditAccounts creditAccounts;
    private final ClipProviderRunStartGuard clipGuard;
    private final TransactionTemplate transactions;
    private final boolean workflowEnabled;
    private final Duration lease;

    SystemRunService(WorkflowRunRepository runs, RunStepRepository runSteps, StepExecutorRegistry registry,
            MediaJobs mediaJobs, RunViewFactsFactory viewFacts, RunStartGuards runStartGuards,
            RunCreation runCreation, StepPricer pricer, CreditAccounts creditAccounts,
            ClipProviderRunStartGuard clipGuard, TransactionTemplate transactions,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled,
            @Value("${flowcortex.workflow.lease-seconds}") long leaseSeconds) {
        this.lease = Duration.ofSeconds(leaseSeconds);
        this.runs = runs;
        this.runSteps = runSteps;
        this.registry = registry;
        this.mediaJobs = mediaJobs;
        this.viewFacts = viewFacts;
        this.runStartGuards = runStartGuards;
        this.runCreation = runCreation;
        this.pricer = pricer;
        this.creditAccounts = creditAccounts;
        this.clipGuard = clipGuard;
        this.transactions = transactions;
        this.workflowEnabled = workflowEnabled;
    }

    @Override
    public WorkflowEstimateView quote(UUID ownerId, SystemRunRequest request) {
        requireAvailable();
        return price(compile(request));
    }

    // Not @Transactional: the sources are copied before the run's own transaction opens.
    @Override
    public RunView start(UUID ownerId, SystemRunRequest request, long agreedCredits, String requestKey) {
        if (requestKey == null || requestKey.isBlank()) {
            throw new IllegalArgumentException("A system run needs a request key");
        }
        requireAvailable();
        // A repeated start answers with its run before any cost guard or object copy runs again.
        Optional<RunView> started = existing(ownerId, requestKey);
        if (started.isPresent()) {
            return started.get();
        }
        try {
            return RunRequestKeys.orWinner(() -> startNew(ownerId, request, agreedCredits, requestKey),
                    runs, runSteps, registry, mediaJobs::isDownloadable, viewFacts, ownerId, requestKey);
        } catch (InsufficientCreditsException e) {
            // The other of two racing starts may have started, and been charged, since the lookup above.
            return existing(ownerId, requestKey).orElseThrow(() -> e);
        }
    }

    @Override
    public Optional<UUID> started(UUID ownerId, String requestKey) {
        return existing(ownerId, requestKey).map(RunView::id);
    }

    @Override
    public void requireClipRegion() {
        clipGuard.requireRegionForClips();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SystemRunState> states(UUID ownerId, Collection<UUID> runIds) {
        List<WorkflowRun> owned = runs.findAllById(runIds).stream()
                .filter(run -> run.getOwnerId().equals(ownerId) && FilmWorkflow.ID.equals(run.getWorkflowId()))
                .toList();
        if (owned.isEmpty()) {
            return List.of();
        }
        Map<UUID, Long> charged = creditAccounts.enabled()
                ? creditAccounts.chargedForRuns(owned.stream().map(WorkflowRun::getId).toList())
                : Map.of();
        return owned.stream().map(run -> state(run, charged.getOrDefault(run.getId(), 0L))).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Instant> lastHeard(UUID ownerId, Collection<UUID> runIds) {
        return runSteps.findLeases(ownerId, FilmWorkflow.ID, runIds).stream()
                .collect(Collectors.toMap(RunStepRepository.RunLease::getRunId,
                        found -> found.getLeaseUntil().minus(lease)));
    }

    @Override
    @Transactional
    public void refund(UUID ownerId, UUID runId) {
        runs.findByIdAndOwnerId(runId, ownerId)
                .filter(run -> FilmWorkflow.ID.equals(run.getWorkflowId()) && run.getStatus() == RunStatus.COMPLETED)
                .ifPresent(run -> runSteps.findByRunIdOrderByStepOrderAsc(runId).forEach(step -> {
                    // No error code always refunds; an attempt without a charge, or already refunded, writes nothing.
                    for (short attempt = 1; attempt <= step.getAttempt(); attempt++) {
                        creditAccounts.refundStep(runId, step.getId(), attempt, null);
                    }
                }));
    }

    private SystemRunState state(WorkflowRun run, long charged) {
        List<RunStep> steps = runSteps.findByRunIdOrderByStepOrderAsc(run.getId());
        String failureCode = steps.stream().map(RunStep::getErrorCode).filter(code -> code != null)
                .findFirst().orElse(null);
        return new SystemRunState(run.getId(), run.getStatus().name().toLowerCase(Locale.ROOT), failureCode,
                run.getErrorMessage(), charged, run.getStartedAt(), run.getFinishedAt(),
                steps.stream().map(this::stepState).toList());
    }

    private SystemRunState.Step stepState(RunStep step) {
        List<RunResultView.Output> outputs = WorkflowMapper.downloadableOutputs(step, mediaJobs::isDownloadable)
                .stream()
                .map(output -> new RunResultView.Output(output.name(), output.bucket(), output.objectKey(),
                        output.mime(), output.bytes()))
                .toList();
        return new SystemRunState.Step(step.getStepOrder(), step.getType(),
                step.getStatus().name().toLowerCase(Locale.ROOT), step.getErrorCode(), step.effectiveOutput(),
                outputs);
    }

    private Optional<RunView> existing(UUID ownerId, String requestKey) {
        return RunRequestKeys.existing(runs, runSteps, registry, mediaJobs::isDownloadable, viewFacts, ownerId,
                requestKey);
    }

    private RunView startNew(UUID ownerId, SystemRunRequest request, long agreedCredits, String requestKey) {
        List<WorkflowStep> steps = compile(request);
        WorkflowEstimateView quote = price(steps);
        if (!quote.complete() || quote.totalCredits() != agreedCredits) {
            throw new ConflictException(new LocalizedMessage("workflow.systemRun.priceChanged"), CODE_PRICE_CHANGED);
        }
        Optional<StepExecutor> unavailable = registry.firstUnavailable(
                steps.stream().map(WorkflowStep::getType).toList());
        if (unavailable.isPresent()) {
            throw unavailable.get().unavailableRefusal();
        }
        runStartGuards.check(ownerId, FilmWorkflow.ID, steps, new StartContext(false));
        UUID runId = UUID.randomUUID();
        List<MediaAssetInput> sources = request.sources().stream()
                .filter(source -> source.stockKey() == null)
                .map(source -> resolve(ownerId, source))
                .toList();
        List<MediaAssetInput> copies = sources.isEmpty() ? List.of() : mediaJobs.copyRunSources(runId, sources);
        List<MediaJobs.StockSound> sounds = request.sources().stream()
                .filter(source -> source.stockKey() != null)
                .map(source -> mediaJobs.copyStockSound(runId, source.name(), source.stockKey()))
                .toList();
        // One transaction with the run, so that a start that fails or loses its race registers no sound.
        return transactions.execute(status -> {
            List<MediaAssetInput> bound = new ArrayList<>(copies);
            sounds.forEach(sound -> bound.add(mediaJobs.registerStockSound(ownerId, sound)));
            return runCreation.create(RunCreation.NewRun
                    .started(runId, FilmWorkflow.ID, ownerId, steps, request.input(), null, null, bound, requestKey)
                    .titled(request.title())
                    .keepingResult(request.keepResult()));
        });
    }

    /** The owner-verified asset behind a source, under the source's name. */
    private MediaAssetInput resolve(UUID ownerId, SystemRunRequest.Source source) {
        MediaAssetInput asset;
        if (source.uploadId() != null) {
            asset = mediaJobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of(source.uploadId()))
                    .getFirst();
        } else if (source.filmPictureId() != null) {
            asset = mediaJobs.filmPicture(ownerId, source.filmPictureId()).orElseThrow(() -> notFound(source));
        } else {
            asset = output(ownerId, source);
        }
        MediaJobInput stored = asset.input();
        return new MediaAssetInput(asset.assetId(),
                new MediaJobInput(source.name(), stored.bucket(), stored.objectKey()));
    }

    private MediaAssetInput output(UUID ownerId, SystemRunRequest.Source source) {
        return runs.findByIdAndOwnerId(source.runId(), ownerId).stream()
                .flatMap(run -> runSteps.findByRunIdOrderByStepOrderAsc(run.getId()).stream())
                .filter(step -> step.getStepOrder() == source.stepOrder() && step.getParentStepId() == null)
                .flatMap(step -> WorkflowMapper.downloadableOutputs(step, mediaJobs::isDownloadable).stream())
                .filter(output -> output.name().equals(source.outputName()))
                .findFirst()
                .flatMap(output -> mediaJobs.outputAsset(ownerId, output.bucket(), output.objectKey()))
                .orElseThrow(() -> notFound(source));
    }

    private static NotFoundException notFound(SystemRunRequest.Source source) {
        return new NotFoundException(new LocalizedMessage("workflow.systemRun.sourceNotFound", source.name()),
                "workflow.systemRun.sourceNotFound");
    }

    /** The request's steps as run definitions; refuses a request the engine could not run. */
    private List<WorkflowStep> compile(SystemRunRequest request) {
        Set<String> names = request.sources().stream().map(SystemRunRequest.Source::name)
                .collect(Collectors.toSet());
        List<WorkflowStep> steps = new ArrayList<>();
        for (SystemRunRequest.Step step : request.steps()) {
            int order = steps.size() + 1;
            if (!registry.knownTypes().contains(step.type())) {
                throw new IllegalArgumentException("Unknown step type: " + step.type());
            }
            requireObject(step.config());
            String fault = StoredWithOutputsResolver.declarationFault(step.config(), order);
            if (fault != null) {
                throw new IllegalArgumentException("Step " + order + ": " + fault);
            }
            Set<String> keys = new HashSet<>();
            for (RunInputShape.Named named : RunInputShape.namedInputs(step.config())) {
                if (!names.contains(named.source()) || !keys.add(named.inputKey())) {
                    throw new IllegalArgumentException("Step " + order + " names an unknown source or a key twice: "
                            + named.source());
                }
            }
            steps.add(new WorkflowStep(UUID.randomUUID(), FilmWorkflow.ID, (short) order, step.name(), step.type(),
                    null, step.config()));
        }
        return List.copyOf(steps);
    }

    private static void requireObject(String config) {
        if (config == null) {
            return;
        }
        try {
            JsonNode tree = JSON.readTree(config);
            if (tree == null || !tree.isObject()) {
                throw new IllegalArgumentException("A step config must be a JSON object");
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("A step config must be a JSON object", e);
        }
    }

    private WorkflowEstimateView price(List<WorkflowStep> steps) {
        return EstimateBreakdown.of(steps.stream().map(EstimateBreakdown.Item::of).toList(), pricer,
                pricer::typePrices);
    }

    private void requireAvailable() {
        if (!workflowEnabled) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("workflow.disabled"));
        }
        if (!mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.AdminRunDetailView;
import com.flowcortex.workflow.api.AdminRunFilter;
import com.flowcortex.workflow.api.AdminRunView;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.MediaJobView;
import com.flowcortex.workflow.api.RerunOf;
import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.api.RunInputView;
import com.flowcortex.workflow.api.RunOutputUrlView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.RunWithWorkflowName;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link WorkflowRunService}. {@link #startRun} is tx#1 of the async
 * after-commit execution model: creates the {@code WorkflowRun} + its {@code pending} {@code
 * RunStep}s, commits, and publishes {@link WorkflowRunStartedEvent} — {@link
 * RunAdvancer} picks it up AFTER commit and drives execution, so this method returns before
 * any step runs.
 *
 * <p>A run whose first step processes media starts from the caller's upload: the object is looked
 * up under a key derived from the caller and the upload id — never a bucket or key the client
 * sent — and that reference becomes the step's stored input, the only one it is dispatched with.
 */
@Service
class WorkflowRunServiceImpl implements WorkflowRunService {

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowRunServiceImpl.class);

    /** Kept out of a displayed file name: control and format characters, and path separators. */
    private static final Pattern UNSAFE_IN_FILE_NAME = Pattern.compile("[\\p{Cc}\\p{Cf}/\\\\]");
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final Pattern INDEXED = Pattern.compile("\\[(\\d{1,3})]");

    /** Open ends of the admin start-time filter: outside any real run, inside what PostgreSQL stores. */
    private static final Instant EARLIEST_START = Instant.EPOCH;
    private static final Instant LATEST_START = Instant.parse("9999-12-31T00:00:00Z");

    private static final ObjectMapper OUTPUTS_READER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WorkflowRepository workflowRepository;
    private final WorkflowRunRepository workflowRunRepository;
    private final RunStepRepository runStepRepository;
    private final StepExecutorRegistry registry;
    private final MediaJobs mediaJobs;
    private final UserDirectory userDirectory;
    private final RunStartPreflight preflight;
    private final RunCreation runCreation;
    private final CreditAccounts creditAccounts;
    private final RunViewFactsFactory viewFacts;

    @Autowired
    WorkflowRunServiceImpl(WorkflowRepository workflowRepository, WorkflowRunRepository workflowRunRepository,
            RunStepRepository runStepRepository, StepExecutorRegistry registry, MediaJobs mediaJobs,
            UserDirectory userDirectory, RunStartPreflight preflight, RunCreation runCreation,
            CreditAccounts creditAccounts, RunViewFactsFactory viewFacts) {
        this.creditAccounts = creditAccounts;
        this.viewFacts = viewFacts;
        this.workflowRepository = workflowRepository;
        this.workflowRunRepository = workflowRunRepository;
        this.runStepRepository = runStepRepository;
        this.registry = registry;
        this.mediaJobs = mediaJobs;
        this.userDirectory = userDirectory;
        this.preflight = preflight;
        this.runCreation = runCreation;
    }

    /** Builds its own preflight from the pieces it is made of, so a test wires the service without the bean. */
    WorkflowRunServiceImpl(WorkflowRepository workflowRepository, ServedDefinitions servedDefinitions,
            WorkflowRunRepository workflowRunRepository, RunStepRepository runStepRepository,
            StepExecutorRegistry registry, MediaJobs mediaJobs, UserDirectory userDirectory,
            RunStartGuards runStartGuards, RunCreation runCreation, CreditAccounts creditAccounts,
            RunViewFactsFactory viewFacts, boolean workflowEnabled) {
        this(workflowRepository, workflowRunRepository, runStepRepository, registry, mediaJobs, userDirectory,
                new RunStartPreflight(workflowRepository, servedDefinitions, registry, mediaJobs, runStartGuards,
                        workflowEnabled),
                runCreation, creditAccounts, viewFacts);
    }

    @Override
    public RunView startRun(UUID currentUserId, UUID workflowId, String input) {
        return startRun(currentUserId, workflowId, input, null, null);
    }

    @Override
    public RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, String originalName) {
        return startRun(currentUserId, workflowId, input, uploadId, null, originalName);
    }

    @Override
    public RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, List<UUID> uploadIds,
            String originalName) {
        return startRun(currentUserId, workflowId, input, uploadId, uploadIds, originalName, null, false);
    }

    // Not @Transactional: the checks, the upload lookup and the copy into the run's inputs all run
    // before the run's own transaction opens, so no database transaction waits on the object store.
    @Override
    public RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, List<UUID> uploadIds,
            String originalName, RunOptions options, boolean acknowledgeCost) {
        return start(currentUserId, workflowId, new Given(input, uploadId, uploadIds, originalName, null), options,
                acknowledgeCost, null, null);
    }

    @Override
    public RunView startRerun(UUID currentUserId, UUID workflowId, String input, Map<String, Object> values,
            boolean acknowledgeCost, String requestKey, RerunOf rerunOf) {
        return start(currentUserId, workflowId, new Given(input, null, null, null, values), null, acknowledgeCost,
                requestKey, rerunOf);
    }

    @Override
    public RunView startRun(UUID currentUserId, UUID workflowId, String input, UUID uploadId, List<UUID> uploadIds,
            String originalName, boolean acknowledgeCost, String requestKey) {
        return start(currentUserId, workflowId, new Given(input, uploadId, uploadIds, originalName, null), null,
                acknowledgeCost, requestKey, null);
    }

    @Override
    public RunView startRun(UUID currentUserId, UUID workflowId, Map<String, Object> values, RunOptions options,
            boolean acknowledgeCost, String requestKey) {
        return start(currentUserId, workflowId, new Given(null, null, null, null, values), options, acknowledgeCost,
                requestKey, null);
    }

    /** What the member gave the run: a text or uploads, or, for a workflow with an input form, {@code values}. */
    private record Given(String input, UUID uploadId, List<UUID> uploadIds, String originalName,
            Map<String, Object> values) {

        /** Checked answers as the text and the uploads a first step of {@code firstType} takes. */
        static Given of(InputAnswers answers, String firstType) {
            List<UUID> files = answers.uploads().stream().map(InputAnswers.Upload::id).toList();
            boolean one = files.size() == 1 && !"ingest_image".equals(firstType);
            return new Given(answers.text(), one ? files.getFirst() : null, one || files.isEmpty() ? null : files,
                    null, null);
        }
    }

    private RunView start(UUID currentUserId, UUID workflowId, Given given, RunOptions options,
            boolean acknowledgeCost, String requestKey, RerunOf rerunOf) {
        Workflow workflow = preflight.resolve(currentUserId, workflowId);
        // A retried start answers with its run before any cost guard or object copy runs again.
        Optional<RunView> started = RunRequestKeys.existing(workflowRunRepository, runStepRepository, registry,
                mediaJobs::isDownloadable, viewFacts, currentUserId, requestKey);
        if (started.isPresent()) {
            return started.get();
        }
        return RunRequestKeys.orWinner(
                () -> startNew(currentUserId, workflow, given, options, acknowledgeCost, requestKey, rerunOf),
                workflowRunRepository, runStepRepository, registry,
                mediaJobs::isDownloadable, viewFacts, currentUserId, requestKey);
    }

    private RunView startNew(UUID currentUserId, Workflow workflow, Given given, RunOptions options,
            boolean acknowledgeCost, String requestKey, RerunOf rerunOf) {
        ServedDefinitions.ServedSteps served = preflight.served(currentUserId, workflow);
        List<InputField> fields = served.inputFields();
        InputAnswers.requireSameKind(fields, given.values() != null);
        // Before the guards, which take a place in the member's daily allowance: refused answers cost nothing.
        InputAnswers answers = fields.isEmpty() ? null : InputAnswers.check(fields, given.values());
        List<WorkflowStep> stepDefs = preflight.checkSteps(currentUserId, workflow, served, acknowledgeCost);
        if (answers == null) {
            return create(currentUserId, workflow, stepDefs, given, options, null, requestKey, rerunOf);
        }
        requireAnsweredLink(fields, answers, stepDefs);
        try {
            return create(currentUserId, workflow, stepDefs,
                    Given.of(answers, stepDefs.isEmpty() ? null : stepDefs.getFirst().getType()), options, answers,
                    requestKey, rerunOf);
        } catch (UploadRejectedException refused) {
            throw answerRefused(fileKeyOf(answers, refused.field()), refused.detail());
        }
    }

    /** With a form the link the first step downloads may be any text field, or the whole form when it names none. */
    private static void requireAnsweredLink(List<InputField> fields, InputAnswers answers,
            List<WorkflowStep> stepDefs) {
        if (stepDefs.isEmpty() || !WorkflowMapper.takesLink(stepDefs.getFirst())) {
            return;
        }
        Optional<String> named = StepReferences.inputKey(stepDefs.getFirst().getInputRef());
        String link = named.map(key -> answers.values().get(key)).orElse(named.isPresent() ? null : answers.text());
        if (FetchVideoConfig.linkFault(link) != null) {
            String key = named.orElseGet(() -> fields.stream()
                    .filter(field -> InputField.LINK.equals(field.type())).findFirst().orElse(fields.getFirst()).key());
            throw answerRefused(key, new LocalizedMessage("workflow.start.linkRequired"));
        }
    }

    /** The field a refusal of {@code uploadId} or {@code uploadIds[n]} belongs to. */
    private static String fileKeyOf(InputAnswers answers, String uploadField) {
        Matcher indexed = INDEXED.matcher(uploadField == null ? "" : uploadField);
        int index = indexed.find() ? Integer.parseInt(indexed.group(1)) : 0;
        List<InputAnswers.Upload> uploads = answers.uploads();
        return uploads.isEmpty() ? "" : uploads.get(Math.min(index, uploads.size() - 1)).key();
    }

    private static UnprocessableEntityException answerRefused(String key, LocalizedMessage reason) {
        return new UnprocessableEntityException(new LocalizedMessage("workflow.form.invalid"), InputAnswers.CODE,
                Map.of("values." + key, reason));
    }

    /** {@code answers} is null for a workflow without an input form. */
    private RunView create(UUID currentUserId, Workflow workflow, List<WorkflowStep> stepDefs, Given given,
            RunOptions options, InputAnswers answers, String requestKey, RerunOf rerunOf) {
        String input = given.input();
        UUID uploadId = given.uploadId();
        List<UUID> uploadIds = given.uploadIds();
        if (answers == null && !stepDefs.isEmpty() && WorkflowMapper.takesLink(stepDefs.getFirst())
                && FetchVideoConfig.linkFault(input) != null) {
            throw new UploadRejectedException("input", new LocalizedMessage("workflow.start.linkRequired"));
        }

        boolean mediaWorkflow = !stepDefs.isEmpty() && registry.snapshotsRunInputs(stepDefs.getFirst().getType());
        String runInput = input;
        boolean singleUpload = false;
        List<MediaAssetInput> assetInputs = List.of();
        if (mediaWorkflow) {
            if (DocumentReadStepExecutor.TYPE.equals(stepDefs.getFirst().getType())) {
                if (uploadId == null) {
                    throw new UploadRejectedException("uploadId", new LocalizedMessage("upload.documentRequired"));
                }
                assetInputs = List.of(mediaJobs.resolveDocumentUpload(currentUserId, uploadId));
                singleUpload = true;
            } else if (uploadIds != null && !uploadIds.isEmpty()) {
                assetInputs = mediaJobs.resolveImageUploads(UploadPurpose.RUN_INPUT, currentUserId, uploadIds);
            } else if (uploadId != null) {
                assetInputs = List.of(mediaJobs.resolveUpload(currentUserId, uploadId));
                singleUpload = true;
            } else {
                throw new UploadRejectedException("uploadId", new LocalizedMessage("upload.mediaRequired"));
            }
            runInput = answers == null ? displayName(given.originalName()) : answers.text();
        }

        UUID runId = UUID.randomUUID();
        List<MediaAssetInput> copies = assetInputs.isEmpty() ? List.of() : mediaJobs.copyRunInputs(runId, assetInputs);
        List<MediaJobInput> copied = copies.stream().map(MediaAssetInput::input).toList();
        // The remote step reads a JSON object as its one input and an array as several.
        String stepInputJson = copied.isEmpty() ? null : json(singleUpload ? copied.getFirst() : copied);

        String displayedInput = runInput;
        RunOptions chosen = options == null ? RunOptions.DEFAULTS : options;
        String runOptions = json(chosen.voice() != null ? chosen
                : new RunOptions(RunOptions.DEFAULTS.voice(), chosen.sales()));
        return runCreation.create(RunCreation.NewRun.started(runId, workflow.getId(), currentUserId, stepDefs,
                displayedInput, runOptions, stepInputJson, copies, requestKey).repeating(rerunOf)
                .withInputValues(answers == null ? null : answers.valuesJson()));
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(value.getClass().getSimpleName() + " could not be serialized", e);
        }
    }

    /** The member's file name as it may be shown back: nothing that could act as a path or a control, at most 255 characters. */
    private static String displayName(String originalName) {
        if (originalName == null) {
            return null;
        }
        String cleaned = UNSAFE_IN_FILE_NAME.matcher(originalName).replaceAll("");
        if (cleaned.codePointCount(0, cleaned.length()) > MAX_FILE_NAME_LENGTH) {
            cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, MAX_FILE_NAME_LENGTH));
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    @Override
    @Transactional(readOnly = true)
    public RunView getRun(UUID currentUserId, UUID runId) {
        WorkflowRun run = workflowRunRepository.findByIdAndOwnerId(runId, currentUserId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        List<RunStep> steps = runStepRepository.findByRunIdOrderByStepOrderAsc(runId);
        return WorkflowMapper.toRunView(run, steps, runStepRepository.findCurrentChildren(runId), registry::isRemote,
                mediaJobs::isDownloadable, viewFacts.of(run, steps));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RunInputView> getRunInputs(UUID currentUserId, UUID runId) {
        workflowRunRepository.findByIdAndOwnerId(runId, currentUserId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        return mediaJobs.runInputs(runId).stream()
                .map(input -> new RunInputView(input.bindingKey(), input.kind(), input.mimeType(), input.url(),
                        input.expiresAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public RunOutputUrlView getOutputUrl(UUID currentUserId, UUID runId, int stepOrder, String name) {
        DownloadableOutput output = downloadableOutput(currentUserId, runId, stepOrder, name);
        MediaDownload download = mediaJobs.presignedGet(output.bucket(), output.objectKey(), output.name());
        return new RunOutputUrlView(download.url(), download.expiresAt());
    }

    /**
     * The stored output of the caller's run that lies under its step and sits in a downloadable bucket.
     * @throws NotFoundException if the run is not the caller's, or the step or output is absent or not downloadable
     */
    DownloadableOutput downloadableOutput(UUID currentUserId, UUID runId, int stepOrder, String name) {
        workflowRunRepository.findByIdAndOwnerId(runId, currentUserId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        RunStep step = runStepRepository.findByRunIdOrderByStepOrderAsc(runId).stream()
                .filter(candidate -> candidate.getStepOrder() == stepOrder)
                .findFirst()
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.step.notFound", stepOrder, runId)));
        RunStep owner = step;
        Optional<StoredOutput> stored = namedOutput(step, name);
        if (stored.isEmpty() && IterateStepConfig.TYPE.equals(step.getType())) {
            // An iterate step lists its own files only once it completes; its items' files are signed from the start.
            for (RunStep child : runStepRepository.findCurrentChildren(runId)) {
                if (step.getId().equals(child.getParentStepId())) {
                    stored = namedOutput(child, name);
                    if (stored.isPresent()) {
                        owner = child;
                        break;
                    }
                }
            }
        }
        StoredOutput output = stored
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.step.outputNotFound", stepOrder, name)));
        if (!MediaJob.isBelow(MediaJob.outputPrefix(runId, stepOrder), output.objectKey())) {
            LOG.warn("Stored output not signed, it lies outside its step: runId={} stepOrder={} name={} bucket={} key={}",
                    runId, stepOrder, name, output.bucket(), output.objectKey());
            throw new NotFoundException(new LocalizedMessage("workflow.step.outputNotFound", stepOrder, name));
        }
        if (!mediaJobs.isDownloadable(output.bucket())) {
            // An inline step's intermediate in the uploads bucket is recorded but never offered for download.
            LOG.info("Stored output not signed, its bucket is not downloadable: runId={} stepOrder={} name={} bucket={}",
                    runId, stepOrder, name, output.bucket());
            throw new NotFoundException(new LocalizedMessage("workflow.step.outputNotFound", stepOrder, name));
        }
        return new DownloadableOutput(owner.getId(), owner.getAttempt(), output.name(), output.bucket(),
                output.objectKey(), output.mime());
    }

    private Optional<StoredOutput> namedOutput(RunStep step, String name) {
        return storedOutputs(step).stream().filter(candidate -> candidate.name().equals(name)).findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public PageView<AdminRunView> listAllRuns(AdminRunFilter filter, int page, int size) {
        String status = filter.status();
        Page<RunWithWorkflowName> runs = workflowRunRepository.findAllNewestFirst(
                status == null ? null : RunStatus.valueOf(status.toUpperCase(Locale.ROOT)), filter.workflowId(),
                filter.from() == null ? EARLIEST_START : filter.from(), filter.to() == null ? LATEST_START : filter.to(),
                PageRequest.of(page, size));
        // One lookup for the whole page, not one per row.
        Map<UUID, String> emails = userDirectory.findEmailsByIds(
                runs.stream().map(row -> row.run().getOwnerId()).collect(Collectors.toSet()));
        Map<UUID, Long> charged = creditAccounts.enabled() && runs.hasContent()
                ? creditAccounts.chargedForRuns(runs.stream().map(row -> row.run().getId()).toList()) : null;
        return new PageView<>(runs.stream()
                .map(row -> WorkflowMapper.toAdminRunView(row.run(), row.workflowName(),
                        emails.get(row.run().getOwnerId()),
                        charged == null ? null : charged.getOrDefault(row.run().getId(), 0L)))
                .toList(), page, size, runs.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public AdminRunDetailView getAdminRun(UUID runId) {
        WorkflowRun run = workflowRunRepository.findById(runId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        String workflowName = workflowRepository.findById(run.getWorkflowId()).map(Workflow::getName).orElse(null);
        String ownerEmail = userDirectory.findEmailsByIds(List.of(run.getOwnerId())).get(run.getOwnerId());
        Long charged = creditAccounts.enabled() ? creditAccounts.chargedForRun(runId) : null;
        return WorkflowMapper.toAdminRunDetailView(run, workflowName, ownerEmail, charged,
                runStepRepository.findByRunIdOrderByStepOrderAsc(runId), registry::isRemote);
    }

    @Override
    @Transactional(readOnly = true)
    public PageView<MediaJobView> listRemoteSteps(int page, int size, String status) {
        Page<RunStep> steps = runStepRepository.findByTypeNewestFirst(registry.remoteTypes(),
                status == null ? null : RunStepStatus.valueOf(status.toUpperCase(Locale.ROOT)),
                PageRequest.of(page, size));
        return new PageView<>(steps.stream().map(WorkflowMapper::toMediaJobView).toList(), page, size,
                steps.getTotalElements());
    }

    private List<StoredOutput> storedOutputs(RunStep step) {
        if (step.getOutputs() == null) {
            return List.of();
        }
        try {
            return List.of(OUTPUTS_READER.readValue(step.getOutputs(), StoredOutput[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("run_step " + step.getId() + " holds outputs that are not an output list", e);
        }
    }

    /** Where a step's output is stored; this never leaves the server. */
    private record StoredOutput(String name, String bucket, String objectKey, String mime) {
    }

    /** A step attempt's output that may be read from the media bucket; {@code mime} is as the worker reported it. */
    record DownloadableOutput(UUID runStepId, short attempt, String name, String bucket, String objectKey,
            String mime) {
    }
}

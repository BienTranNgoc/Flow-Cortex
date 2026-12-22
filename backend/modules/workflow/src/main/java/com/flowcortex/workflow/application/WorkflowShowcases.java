package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.CoverImages;
import com.flowcortex.workflow.api.CoverImages.Cover;
import com.flowcortex.workflow.application.WorkflowMapper.StoredOutput;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowShowcaseStore;
import com.flowcortex.workflow.infrastructure.WorkflowShowcaseStore.ShowcaseRow;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What an owner shows on a workflow: a cover image from their library and one completed run as the sample. Whoever can
 * read the workflow sees both. Of the run only what its last step produced is shown, and only while it is what the
 * owner previewed and confirmed.
 */
@Service
public class WorkflowShowcases {

    static final int CARD_TEXT_MAX = 280;
    static final int CARD_FILES_MAX = 1;
    static final int DETAIL_TEXT_MAX = 20_000;
    static final int DETAIL_FILES_MAX = 50;

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowShowcases.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** {@code coverAssetId} and the sample's {@code runId} are filled for the owner alone. */
    public record Showcase(UUID workflowId, String coverUrl, UUID coverAssetId, Sample sample) {
    }

    /** The last step's text or files; {@code text} is null when it left files. */
    public record Sample(UUID runId, String text, List<SampleFile> files) {
    }

    public record SampleFile(String name, String mime, String url) {
    }

    /** The sample exactly as a viewer would get it, and the hash that confirms it. */
    public record SamplePreview(String contentHash, Sample sample) {
    }

    /** What a step left to show: its whole text, or its files. */
    private record Content(RunStep step, String text, List<StoredOutput> files) {

        /** Over what the detail page shows; a file counts by where it is stored, since its link changes each time. */
        String hash() {
            List<List<Object>> parts = new ArrayList<>();
            parts.add(Arrays.asList(text == null ? null : cut(text, DETAIL_TEXT_MAX)));
            files.forEach(file -> parts.add(Arrays.asList(file.name(), file.mime(), file.objectKey(), file.bytes())));
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(JSON.writeValueAsBytes(parts)));
            } catch (NoSuchAlgorithmException | JsonProcessingException e) {
                throw new IllegalStateException("Could not hash a sample", e);
            }
        }
    }

    private final WorkflowRepository workflows;
    private final WorkflowWriteAccess writeAccess;
    private final WorkflowShowcaseStore store;
    private final WorkflowRunRepository runs;
    private final RunStepRepository steps;
    private final CoverImages covers;
    private final MediaJobs mediaJobs;
    private final StepExecutorRegistry registry;
    private final SampleInputGuard inputGuard;
    private final PrivateEntryGuard privateEntries;
    private final TransactionTemplate transactions;

    WorkflowShowcases(WorkflowRepository workflows, WorkflowWriteAccess writeAccess, WorkflowShowcaseStore store,
            WorkflowRunRepository runs, RunStepRepository steps, CoverImages covers, MediaJobs mediaJobs,
            StepExecutorRegistry registry, SampleInputGuard inputGuard, PrivateEntryGuard privateEntries,
            TransactionTemplate transactions) {
        this.privateEntries = privateEntries;
        this.workflows = workflows;
        this.writeAccess = writeAccess;
        this.store = store;
        this.runs = runs;
        this.steps = steps;
        this.covers = covers;
        this.mediaJobs = mediaJobs;
        this.registry = registry;
        this.inputGuard = inputGuard;
        this.transactions = transactions;
    }

    /** The showcases of the workflows among {@code ids} the caller can read, cut to what a card shows. */
    @Transactional(readOnly = true)
    public List<Showcase> forCards(UUID callerId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return read(callerId, workflows.findVisibleIds(ids, callerId), CARD_TEXT_MAX, CARD_FILES_MAX);
    }

    /**
     * One workflow's showcase in full; empty fields when it has none.
     *
     * @throws NotFoundException when the caller cannot read the workflow
     */
    @Transactional(readOnly = true)
    public Showcase one(UUID callerId, UUID workflowId) {
        if (workflows.findVisibleTo(workflowId, callerId).isEmpty()) {
            throw new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId));
        }
        return read(callerId, List.of(workflowId), DETAIL_TEXT_MAX, DETAIL_FILES_MAX).stream().findFirst()
                .orElse(new Showcase(workflowId, null, null, null));
    }

    /**
     * Sets the cover, or removes it when {@code assetId} is null.
     *
     * @throws NotFoundException when the image is not a live one of the owner's library
     */
    @Transactional
    public Showcase setCover(UUID callerId, UUID workflowId, UUID assetId) {
        writeAccess.lockForWrite(Caller.member(callerId), workflowId);
        if (assetId != null && covers.links(List.of(new Cover(callerId, assetId))).isEmpty()) {
            throw new NotFoundException(new LocalizedMessage("workflow.cover.imageNotFound"));
        }
        store.setCover(workflowId, assetId);
        return one(callerId, workflowId);
    }

    /**
     * What viewers would see if the owner pinned this run, for the owner to confirm with {@link #pinSample}.
     *
     * @throws NotFoundException when it is not a run of this workflow by its owner, or was deleted
     * @throws ConflictException when the run did not complete
     * @throws LocalizedStatusException 422 when its last step left nothing that can be shown, or repeats the input, or
     *         when the run read a data-store entry that is not marked readable by runners
     */
    public SamplePreview previewSample(UUID callerId, UUID workflowId, UUID runId) {
        Content content = checkedContent(callerId, workflowId, runId);
        Sample sample = sample(content, false, DETAIL_TEXT_MAX, DETAIL_FILES_MAX);
        if (sample == null) {
            throw nothingToShow();
        }
        return new SamplePreview(content.hash(), sample);
    }

    /**
     * Pins the owner's completed run as the sample, with the hash of the preview they confirmed. Refuses what
     * {@link #previewSample} refuses.
     *
     * @throws ConflictException also when the result is no longer the one with {@code contentHash}
     */
    public Showcase pinSample(UUID callerId, UUID workflowId, UUID runId, String contentHash) {
        requireConfirmed(checkedContent(callerId, workflowId, runId), contentHash);
        return transactions.execute(status -> {
            writeAccess.lockForWrite(Caller.member(callerId), workflowId);
            requireConfirmed(ownContent(callerId, workflowId, runId), contentHash);
            store.setSample(workflowId, runId, contentHash);
            return one(callerId, workflowId);
        });
    }

    @Transactional
    public Showcase unpinSample(UUID callerId, UUID workflowId) {
        writeAccess.lockForWrite(Caller.member(callerId), workflowId);
        store.setSample(workflowId, null, null);
        return one(callerId, workflowId);
    }

    /** The run's content after every check. The files are compared outside the transaction, since that reads the store. */
    private Content checkedContent(UUID callerId, UUID workflowId, UUID runId) {
        Content content = transactions.execute(status -> {
            writeAccess.loadForOwnerRead(Caller.member(callerId), workflowId);
            return ownContent(callerId, workflowId, runId);
        });
        try {
            if (inputGuard.repeatsInputFile(runId, content.files())) {
                throw nothingToShow();
            }
        } catch (MediaStoreUnavailableException | IOException e) {
            LOG.warn("workflow.sample outcome=files_unchecked runId={}", runId, e);
            throw new LocalizedStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    new LocalizedMessage("workflow.sample.filesUnchecked"));
        }
        return content;
    }

    private Content ownContent(UUID callerId, UUID workflowId, UUID runId) {
        WorkflowRun run = runs.findByIdAndOwnerId(runId, callerId)
                .filter(found -> found.getWorkflowId().equals(workflowId))
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.run.notFound", runId)));
        if (run.getStatus() != RunStatus.COMPLETED) {
            throw new ConflictException(new LocalizedMessage("workflow.sample.notCompleted"));
        }
        Content content = steps.findLastSteps(List.of(runId)).stream().findFirst().map(this::content).orElse(null);
        if (content == null || registry.ingestTypes().contains(content.step().getType())
                || (content.text() != null && SampleInputGuard.repeatsInput(content.text(), run.getInput()))) {
            throw nothingToShow();
        }
        String privateKey = privateEntries.privateKeys(List.of(runId)).get(runId);
        if (privateKey != null) {
            throw new LocalizedStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    new LocalizedMessage("workflow.sample.privateEntry", privateKey));
        }
        return content;
    }

    private static void requireConfirmed(Content content, String contentHash) {
        if (!content.hash().equals(contentHash)) {
            throw new ConflictException(new LocalizedMessage("workflow.sample.changed"));
        }
    }

    private static LocalizedStatusException nothingToShow() {
        return new LocalizedStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                new LocalizedMessage("workflow.sample.nothingToShow"));
    }

    private List<Showcase> read(UUID callerId, Collection<UUID> ids, int textMax, int filesMax) {
        List<ShowcaseRow> rows = store.find(ids);
        Map<Cover, String> links = covers.links(rows.stream().filter(row -> row.coverAssetId() != null)
                .map(WorkflowShowcases::coverOf).collect(Collectors.toSet()));
        List<UUID> runIds = rows.stream().map(ShowcaseRow::sampleRunId).filter(id -> id != null).toList();
        Map<UUID, RunStep> lastSteps = runIds.isEmpty() ? Map.of() : steps.findLastSteps(runIds).stream()
                .collect(Collectors.toMap(RunStep::getRunId, Function.identity()));
        Map<UUID, Content> contents = new HashMap<>();
        for (ShowcaseRow row : rows) {
            Content content = row.sampleRunId() == null ? null : content(lastSteps.get(row.sampleRunId()));
            if (content != null && content.hash().equals(row.sampleHash())) {
                contents.put(row.sampleRunId(), content);
            }
        }
        // Read again on every view: an owner who takes the mark off an entry takes the samples that read it down.
        contents.keySet().removeAll(privateEntries.privateKeys(contents.keySet()).keySet());
        List<Showcase> showcases = new ArrayList<>(rows.size());
        for (ShowcaseRow row : rows) {
            boolean owned = row.ownerId().equals(callerId);
            String coverUrl = row.coverAssetId() == null ? null : links.get(coverOf(row));
            Content content = contents.get(row.sampleRunId());
            Sample sample = content == null ? null : sample(content, owned, textMax, filesMax);
            if (coverUrl != null || sample != null) {
                showcases.add(new Showcase(row.workflowId(), coverUrl,
                        owned && coverUrl != null ? row.coverAssetId() : null, sample));
            }
        }
        return showcases;
    }

    /** Null when the step left nothing that can be shown. */
    private Content content(RunStep step) {
        if (step == null || step.getStatus() != RunStepStatus.COMPLETED) {
            return null;
        }
        if (!WorkflowMapper.downloadableOutputs(step, bucket -> true).isEmpty()) {
            // A step that left files says in its text where they are stored, so its text is never shown.
            String prefix = MediaJob.outputPrefix(step.getRunId(), step.getStepOrder());
            List<StoredOutput> files = WorkflowMapper.downloadableOutputs(step, mediaJobs::isDownloadable).stream()
                    .filter(output -> output.objectKey() != null && MediaJob.isBelow(prefix, output.objectKey()))
                    .limit(DETAIL_FILES_MAX).toList();
            return files.isEmpty() ? null : new Content(step, null, files);
        }
        String text = step.effectiveOutput();
        return text == null || text.isBlank() ? null : new Content(step, text.strip(), List.of());
    }

    private Sample sample(Content content, boolean owned, int textMax, int filesMax) {
        UUID runId = owned ? content.step().getRunId() : null;
        if (content.text() != null) {
            return new Sample(runId, cut(content.text(), textMax), List.of());
        }
        List<SampleFile> files = signed(content, filesMax);
        return files.isEmpty() ? null : new Sample(runId, null, files);
    }

    private List<SampleFile> signed(Content content, int max) {
        RunStep step = content.step();
        List<SampleFile> files = new ArrayList<>();
        for (StoredOutput output : content.files()) {
            if (files.size() == max) {
                break;
            }
            try {
                files.add(new SampleFile(output.name(), output.mime(),
                        mediaJobs.presignedGet(output.bucket(), output.objectKey(), output.name()).url()));
            } catch (IllegalArgumentException e) {
                LOG.warn("workflow.sample outcome=unsignable runId={} stepOrder={}", step.getRunId(),
                        step.getStepOrder());
            }
        }
        return files;
    }

    private static String cut(String text, int max) {
        return text.codePointCount(0, text.length()) <= max ? text
                : text.substring(0, text.offsetByCodePoints(0, max)) + "…";
    }

    private static Cover coverOf(ShowcaseRow row) {
        return new Cover(row.ownerId(), row.coverAssetId());
    }
}

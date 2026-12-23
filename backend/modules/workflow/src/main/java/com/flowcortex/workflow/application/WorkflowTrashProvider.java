package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import com.flowcortex.workflow.infrastructure.WorkflowTrashStore;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The Trash side of workflows. Restore brings the workflow back private, with its schedules still paused; purge
 * deletes the definition but never a run, so the run history stays readable under the workflow's name.
 */
@Component
class WorkflowTrashProvider implements TrashProvider {

    static final String RUNNING = "workflow.trash.running";

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowTrashProvider.class);
    private static final int PURGE_RANK = 50;

    private final WorkflowTrashStore store;
    private final MediaJobs mediaJobs;
    private final Clock clock;

    WorkflowTrashProvider(WorkflowTrashStore store, MediaJobs mediaJobs, Clock clock) {
        this.store = store;
        this.mediaJobs = mediaJobs;
        this.clock = clock;
    }

    @Override
    public String type() {
        return WorkflowTrash.TYPE;
    }

    @Override
    public int purgeRank() {
        return PURGE_RANK;
    }

    @Override
    public boolean remindsBeforeExpiry() {
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public RestoreOutcome restore(TrashItemRef item) {
        Optional<UUID> id = lockedId(item);
        if (id.isEmpty()) {
            LOG.info("workflow.trash outcome=restore_gone workflowId={}", item.itemId());
            return new RestoreOutcome.Gone();
        }
        store.restorePrivate(id.get(), clock.instant());
        LOG.info("workflow.trash outcome=restored workflowId={}", id.get());
        return new RestoreOutcome.Restored();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PurgeOutcome purge(TrashItemRef item) {
        Optional<UUID> locked = lockedId(item);
        if (locked.isEmpty()) {
            LOG.info("workflow.trash outcome=purge_gone workflowId={}", item.itemId());
            return new PurgeOutcome.Gone();
        }
        UUID id = locked.get();
        if (store.hasLiveRun(id)) {
            LOG.info("workflow.trash outcome=purge_blocked workflowId={} code=running", id);
            return new PurgeOutcome.Blocked(RUNNING);
        }
        List<StoredAttachment> images = store.reviewImages(id).stream()
                .map(image -> new StoredAttachment(image.bucket(), image.objectKey(), image.contentType(),
                        image.sizeBytes())).toList();
        boolean rowDeleted = store.purge(id, clock.instant());
        releaseAfterCommit(id, images);
        LOG.info("workflow.trash outcome=purged workflowId={} rowDeleted={}", id, rowDeleted);
        return new PurgeOutcome.Purged();
    }

    private Optional<UUID> lockedId(TrashItemRef item) {
        try {
            UUID id = UUID.fromString(item.itemId());
            return store.lockTrashed(id, item.ownerId()) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private void releaseAfterCommit(UUID workflowId, List<StoredAttachment> images) {
        if (images.isEmpty()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    mediaJobs.releaseAttachments(images);
                } catch (RuntimeException e) {
                    LOG.warn("workflow.trash outcome=image_release_failed workflowId={} count={} error={}", workflowId,
                            images.size(), e.getClass().getSimpleName());
                }
            }
        });
    }
}

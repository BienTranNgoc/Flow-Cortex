package com.flowcortex.asset.application;

import com.flowcortex.asset.api.AssetUsage;
import com.flowcortex.asset.domain.SourceType;
import com.flowcortex.asset.infrastructure.AssetTrashStore;
import com.flowcortex.asset.infrastructure.AssetTrashStore.TrashedAsset;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Trash side of library assets. Restore clears the Trash mark; purge deletes the row and its tags, never the
 * stored file itself, and after commit hands a run input's copy or a direct upload's file back to expiry.
 *
 * <p>Rank 100 puts assets after every type whose purge removes entity parts or other rows that name an asset.
 */
@Component
class AssetTrashProvider implements TrashProvider {

    static final String TYPE = "asset";
    static final String IN_USE = "asset.trash.inUse";
    static final String REGISTERING = "asset.trash.registering";

    private static final Logger LOG = LoggerFactory.getLogger(AssetTrashProvider.class);
    private static final int PURGE_RANK = 100;
    private static final String SOURCE_UPLOAD = "upload";
    private static final String SOURCE_LIBRARY = "library";

    private final AssetTrashStore store;
    private final AssetUsage usage;
    private final ApplicationEventPublisher events;

    AssetTrashProvider(AssetTrashStore store, AssetUsage usage, ApplicationEventPublisher events) {
        this.store = store;
        this.usage = usage;
        this.events = events;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public int purgeRank() {
        return PURGE_RANK;
    }

    @Override
    public boolean remindsBeforeExpiry() {
        return false;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public RestoreOutcome restore(TrashItemRef item) {
        Optional<UUID> id = assetId(item);
        if (id.isEmpty() || !store.restore(id.get(), item.ownerId())) {
            LOG.info("asset.trash outcome=restore_gone assetId={}", id.map(UUID::toString).orElse("-"));
            return new RestoreOutcome.Gone();
        }
        LOG.info("asset.trash outcome=restored assetId={}", id.get());
        return new RestoreOutcome.Restored();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PurgeOutcome purge(TrashItemRef item) {
        Optional<UUID> id = assetId(item);
        Optional<TrashedAsset> locked = id.flatMap(value -> store.lockTrashed(value, item.ownerId()));
        if (locked.isEmpty()) {
            LOG.info("asset.trash outcome=purge_gone assetId={}", id.map(UUID::toString).orElse("-"));
            return new PurgeOutcome.Gone();
        }
        TrashedAsset asset = locked.get();
        if (!usage.usersOf(asset.spaceId(), List.of(asset.id())).isEmpty()) {
            LOG.info("asset.trash outcome=purge_blocked assetId={} spaceId={} code=in_use", asset.id(),
                    asset.spaceId());
            return new PurgeOutcome.Blocked(IN_USE);
        }
        boolean upload = SOURCE_UPLOAD.equals(asset.source());
        boolean direct = SOURCE_LIBRARY.equals(asset.source());
        // A direct upload belongs to no run, so no registration can insert it again.
        if (!direct && store.registrationPending(asset.runId(),
                upload ? SourceType.RUN_INPUTS : SourceType.RUN_OUTPUTS)) {
            LOG.info("asset.trash outcome=purge_blocked assetId={} spaceId={} code=registering", asset.id(),
                    asset.spaceId());
            return new PurgeOutcome.Blocked(REGISTERING);
        }
        store.delete(asset.id());
        if (upload || direct) {
            events.publishEvent(new AssetFileReleaseRequested(asset.id(), asset.bucket(), asset.objectKey()));
        }
        LOG.info("asset.trash outcome=purged assetId={} spaceId={}", asset.id(), asset.spaceId());
        return new PurgeOutcome.Purged();
    }

    /** The asset id the entry names; empty when the entry's item id is not a canonical UUID, so no row can match. */
    private static Optional<UUID> assetId(TrashItemRef item) {
        try {
            UUID id = UUID.fromString(item.itemId());
            return id.toString().equals(item.itemId()) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}

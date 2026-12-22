package com.flowcortex.asset.application;

import com.flowcortex.asset.api.AssetUsage;
import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.asset.domain.AssetEdits.Action;
import com.flowcortex.asset.domain.AssetEdits.Bulk;
import com.flowcortex.asset.domain.AssetEdits.Patch;
import com.flowcortex.asset.infrastructure.AssetMutationStore;
import com.flowcortex.asset.infrastructure.AssetMutationStore.LiveAsset;
import com.flowcortex.asset.infrastructure.AssetMutationStore.TagState;
import com.flowcortex.trash.api.TrashBin;
import com.flowcortex.trash.api.TrashRecord;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a member changes in their space's library: edit one asset, move it to the Trash, or apply one action to
 * many. Every write locks the rows first, in id order, then checks entity use, then writes, so two overlapping
 * requests serialize and an asset trashed a moment ago answers like an unknown one. Logs carry ids and outcome
 * codes only, never a title or a tag.
 */
@Service
@Transactional
public class AssetMutations {

    static final String LOCATION_CODE = "trash.location.assets";
    private static final String TRASH_TYPE = "asset";
    private static final Logger LOG = LoggerFactory.getLogger(AssetMutations.class);

    /** Why a bulk request left an asset out. */
    public enum SkipReason {
        NOT_FOUND("notFound"), TAG_LIMIT("tagLimit"), IN_USE("inUse");

        private final String wire;

        SkipReason(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /** An asset a bulk request did not change; {@code entities} is set only for {@link SkipReason#IN_USE}. */
    public record Skipped(UUID id, SkipReason reason, List<AssetUser> entities) {
    }

    /** The bulk answer: ids it changed and ids it left, both in request order. */
    public record BulkResult(List<UUID> succeeded, List<Skipped> skipped) {
    }

    private final AssetMutationStore store;
    private final AssetUsage usage;
    private final TrashBin trash;

    public AssetMutations(AssetMutationStore store, AssetUsage usage, TrashBin trash) {
        this.store = store;
        this.usage = usage;
        this.trash = trash;
    }

    /**
     * Applies the fields the patch carries to one live asset of the space.
     *
     * @throws com.flowcortex.shared.web.NotFoundException 404 {@code asset.notFound} for a malformed, unknown,
     *         foreign or trashed id
     * @throws com.flowcortex.asset.domain.AssetRequestRejected naming {@code tags} over the 20-tag limit
     */
    public void update(UUID spaceId, String idText, Patch patch) {
        UUID id = requireId(idText);
        lockOne(spaceId, id);
        patch.tags().ifPresent(labels -> {
            store.requireWithinTagLimit(labels);
            Map<String, String> shown = store.spaceLabels(spaceId, labels);
            store.replaceTags(id, spaceId, labels.stream().map(shown::get).toList());
        });
        store.update(id, spaceId, patch.title(), patch.favorite());
        LOG.info("asset.mutation space={} asset={} outcome=updated", spaceId, id);
    }

    /**
     * Moves one live asset to the Trash, recording it whatever the Trash switch says.
     *
     * @throws AssetInUse when entities still name the asset and {@code force} is false
     * @throws com.flowcortex.shared.web.NotFoundException 404 {@code asset.notFound} as for {@link #update}
     */
    public void trash(UUID spaceId, UUID callerId, String idText, boolean force) {
        UUID id = requireId(idText);
        LiveAsset asset = lockOne(spaceId, id);
        if (!force) {
            List<AssetUser> users = usage.usersOf(spaceId, List.of(id)).getOrDefault(id, List.of());
            if (!users.isEmpty()) {
                LOG.info("asset.mutation space={} asset={} outcome=in_use", spaceId, id);
                throw new AssetInUse(users);
            }
        }
        store.markTrashed(spaceId, List.of(id), callerId);
        record(asset, callerId);
        LOG.info("asset.mutation space={} asset={} outcome=trashed", spaceId, id);
    }

    /** Applies one action to the live assets among the ids; the rest are skipped with a reason. */
    public BulkResult bulk(UUID spaceId, UUID callerId, Bulk request) {
        Map<UUID, LiveAsset> live = store.lockLive(spaceId, request.ids());
        List<UUID> succeeded = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        Set<UUID> changed = new HashSet<>();
        List<UUID> found = request.ids().stream().filter(live::containsKey).toList();
        for (UUID id : request.ids()) {
            if (!live.containsKey(id)) {
                skipped.add(new Skipped(id, SkipReason.NOT_FOUND, null));
            }
        }
        if (!found.isEmpty()) {
            switch (request.action()) {
                case FAVORITE, UNFAVORITE -> {
                    store.setFavorite(spaceId, found, request.action() == Action.FAVORITE);
                    changed.addAll(found);
                }
                case UNTAG -> {
                    store.deleteTag(spaceId, found, request.tag());
                    changed.addAll(found);
                }
                case TAG -> tag(spaceId, request.tag(), found, changed, skipped);
                case TRASH -> trashAll(spaceId, callerId, request.force(), live, found, changed, skipped);
                default -> throw new IllegalStateException("Unhandled bulk action " + request.action());
            }
        }
        found.stream().filter(changed::contains).forEach(succeeded::add);
        Map<UUID, Integer> position = new HashMap<>();
        for (int i = 0; i < request.ids().size(); i++) {
            position.putIfAbsent(request.ids().get(i), i);
        }
        skipped.sort(Comparator.comparingInt(entry -> position.get(entry.id())));
        LOG.info("asset.mutation space={} action={} outcome=bulk succeeded={} skipped={}", spaceId,
                request.action(), succeeded.size(), skipped.size());
        return new BulkResult(succeeded, skipped);
    }

    private void tag(UUID spaceId, String typed, List<UUID> found, Set<UUID> changed, List<Skipped> skipped) {
        String label = store.spaceLabels(spaceId, List.of(typed)).get(typed);
        Map<UUID, TagState> states = store.tagStates(found, label);
        List<UUID> tagged = new ArrayList<>();
        for (UUID id : found) {
            TagState state = states.get(id);
            if (state != null && state.count() >= AssetMutationStore.MAX_TAGS && !state.hasKey()) {
                skipped.add(new Skipped(id, SkipReason.TAG_LIMIT, null));
            } else {
                tagged.add(id);
            }
        }
        if (!tagged.isEmpty()) {
            store.insertTag(spaceId, tagged, label);
            changed.addAll(tagged);
        }
    }

    private void trashAll(UUID spaceId, UUID callerId, boolean force, Map<UUID, LiveAsset> live, List<UUID> found,
            Set<UUID> changed, List<Skipped> skipped) {
        Map<UUID, List<AssetUser>> users = force ? Map.of() : usage.usersOf(spaceId, found);
        List<UUID> free = new ArrayList<>();
        for (UUID id : found) {
            if (users.containsKey(id)) {
                skipped.add(new Skipped(id, SkipReason.IN_USE, users.get(id)));
            } else {
                free.add(id);
            }
        }
        if (!free.isEmpty()) {
            Collection<UUID> trashed = store.markTrashed(spaceId, free, callerId);
            trashed.forEach(id -> record(live.get(id), callerId));
            changed.addAll(trashed);
        }
    }

    private void record(LiveAsset asset, UUID callerId) {
        trash.record(new TrashRecord(TRASH_TYPE, asset.id().toString(), asset.ownerId(), callerId, asset.title(),
                LOCATION_CODE));
    }

    private UUID requireId(String idText) {
        UUID id = SpaceAssetLibrary.parseId(idText);
        if (id == null) {
            throw SpaceAssetLibrary.notFound();
        }
        return id;
    }

    private LiveAsset lockOne(UUID spaceId, UUID id) {
        LiveAsset asset = store.lockLive(spaceId, List.of(id)).get(id);
        if (asset == null) {
            LOG.info("asset.mutation space={} asset={} outcome=not_found", spaceId, id);
            throw SpaceAssetLibrary.notFound();
        }
        return asset;
    }
}

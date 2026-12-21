package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.AssetUsage;
import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.asset.application.AssetMutations.BulkResult;
import com.flowcortex.asset.application.AssetMutations.SkipReason;
import com.flowcortex.asset.domain.AssetEdits.Action;
import com.flowcortex.asset.domain.AssetEdits.Bulk;
import com.flowcortex.asset.domain.AssetEdits.Patch;
import com.flowcortex.asset.infrastructure.AssetMutationStore;
import com.flowcortex.asset.infrastructure.AssetMutationStore.LiveAsset;
import com.flowcortex.asset.infrastructure.AssetMutationStore.TagState;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.trash.api.TrashBin;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssetMutationsTest {

    private final AssetMutationStore store = mock(AssetMutationStore.class);
    private final AssetUsage usage = mock(AssetUsage.class);
    private final TrashBin trash = mock(TrashBin.class);
    private final AssetMutations mutations = new AssetMutations(store, usage, trash);

    private final UUID space = UUID.randomUUID();
    private final UUID caller = UUID.randomUUID();

    private LiveAsset live(UUID id) {
        return new LiveAsset(id, "Title", caller);
    }

    @Test
    void bulkSkipsComeBackInRequestOrderAcrossReasons() {
        UUID busy = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        UUID free = UUID.randomUUID();
        List<UUID> ids = List.of(busy, missing, free);
        when(store.lockLive(space, ids)).thenReturn(Map.of(busy, live(busy), free, live(free)));
        AssetUser user = new AssetUser(UUID.randomUUID(), "brand", "Brand");
        when(usage.usersOf(space, List.of(busy, free))).thenReturn(Map.of(busy, List.of(user)));
        when(store.markTrashed(space, List.of(free), caller)).thenReturn(List.of(free));

        BulkResult result = mutations.bulk(space, caller, new Bulk(ids, Action.TRASH, null, false));

        assertThat(result.succeeded()).containsExactly(free);
        assertThat(result.skipped()).extracting(AssetMutations.Skipped::id).containsExactly(busy, missing);
        assertThat(result.skipped()).extracting(AssetMutations.Skipped::reason)
                .containsExactly(SkipReason.IN_USE, SkipReason.NOT_FOUND);
        verify(trash).record(any());
    }

    @Test
    void forcedBulkTrashIgnoresUsage() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));
        when(store.markTrashed(space, List.of(id), caller)).thenReturn(List.of(id));

        BulkResult result = mutations.bulk(space, caller, new Bulk(List.of(id), Action.TRASH, null, true));

        assertThat(result.succeeded()).containsExactly(id);
        assertThat(result.skipped()).isEmpty();
        verify(usage, never()).usersOf(any(), anyCollection());
    }

    @Test
    void bulkFavouriteChangesTheLiveOnes() {
        UUID id = UUID.randomUUID();
        UUID gone = UUID.randomUUID();
        when(store.lockLive(space, List.of(gone, id))).thenReturn(Map.of(id, live(id)));

        BulkResult result = mutations.bulk(space, caller, new Bulk(List.of(gone, id), Action.FAVORITE, null, false));

        assertThat(result.succeeded()).containsExactly(id);
        assertThat(result.skipped()).extracting(AssetMutations.Skipped::id).containsExactly(gone);
        verify(store).setFavorite(space, List.of(id), true);
    }

    @Test
    void bulkTagSkipsAssetsAtTheTagLimitUnlessTheyHoldTheKey() {
        UUID full = UUID.randomUUID();
        UUID holder = UUID.randomUUID();
        UUID roomy = UUID.randomUUID();
        List<UUID> ids = List.of(full, holder, roomy);
        when(store.lockLive(space, ids)).thenReturn(Map.of(full, live(full), holder, live(holder), roomy, live(roomy)));
        when(store.spaceLabels(space, List.of("Sale"))).thenReturn(Map.of("Sale", "Sale"));
        when(store.tagStates(ids, "Sale")).thenReturn(Map.of(
                full, new TagState(AssetMutationStore.MAX_TAGS, false),
                holder, new TagState(AssetMutationStore.MAX_TAGS, true),
                roomy, new TagState(1, false)));

        BulkResult result = mutations.bulk(space, caller, new Bulk(ids, Action.TAG, "Sale", false));

        assertThat(result.skipped()).extracting(AssetMutations.Skipped::id).containsExactly(full);
        assertThat(result.skipped().get(0).reason()).isEqualTo(SkipReason.TAG_LIMIT);
        assertThat(result.succeeded()).containsExactly(holder, roomy);
        verify(store).insertTag(space, List.of(holder, roomy), "Sale");
    }

    @Test
    void bulkUntagDeletesTheTag() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));

        BulkResult result = mutations.bulk(space, caller, new Bulk(List.of(id), Action.UNTAG, "Sale", false));

        assertThat(result.succeeded()).containsExactly(id);
        verify(store).deleteTag(space, List.of(id), "Sale");
    }

    @Test
    void trashOfAnUnusedAssetRecordsItInTheBin() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));
        when(usage.usersOf(space, List.of(id))).thenReturn(Map.of());

        mutations.trash(space, caller, id.toString(), false);

        verify(store).markTrashed(space, List.of(id), caller);
        verify(trash).record(any());
    }

    @Test
    void trashOfAnAssetAnEntityUsesIsRefusedUnlessForced() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));
        when(usage.usersOf(space, List.of(id)))
                .thenReturn(Map.of(id, List.of(new AssetUser(UUID.randomUUID(), "brand", "Brand"))));

        assertThatThrownBy(() -> mutations.trash(space, caller, id.toString(), false))
                .isInstanceOf(AssetInUse.class);
        verify(store, never()).markTrashed(any(), anyCollection(), any());

        mutations.trash(space, caller, id.toString(), true);
        verify(store).markTrashed(space, List.of(id), caller);
    }

    @Test
    void trashOfAMalformedOrUnknownIdIsNotFound() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of());

        assertThatThrownBy(() -> mutations.trash(space, caller, "nope", false)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> mutations.trash(space, caller, id.toString(), false))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void updateAppliesTagsAndFieldsAndMapsExistingSpaceLabels() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));
        when(store.spaceLabels(space, List.of("sale", "New"))).thenReturn(Map.of("sale", "Sale", "New", "New"));

        mutations.update(space, id.toString(),
                new Patch(Optional.of("Renamed"), Optional.of(true), Optional.of(List.of("sale", "New"))));

        verify(store).requireWithinTagLimit(List.of("sale", "New"));
        verify(store).replaceTags(id, space, List.of("Sale", "New"));
        verify(store).update(id, space, Optional.of("Renamed"), Optional.of(true));
    }

    @Test
    void updateWithoutTagsSkipsTagReplacement() {
        UUID id = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));

        mutations.update(space, id.toString(), new Patch(Optional.of("Renamed"), Optional.empty(), Optional.empty()));

        verify(store, never()).replaceTags(any(), any(), any());
        verify(store).update(id, space, Optional.of("Renamed"), Optional.empty());
    }

    @Test
    void bulkUnfavoriteAndAllMissingAndAllSkippedPaths() {
        UUID id = UUID.randomUUID();
        UUID full = UUID.randomUUID();
        UUID busy = UUID.randomUUID();
        when(store.lockLive(space, List.of(id))).thenReturn(Map.of(id, live(id)));

        BulkResult unfavorited = mutations.bulk(space, caller, new Bulk(List.of(id), Action.UNFAVORITE, null, false));
        assertThat(unfavorited.succeeded()).containsExactly(id);
        verify(store).setFavorite(space, List.of(id), false);

        when(store.lockLive(space, List.of(full))).thenReturn(Map.of());
        BulkResult noneFound = mutations.bulk(space, caller, new Bulk(List.of(full), Action.FAVORITE, null, false));
        assertThat(noneFound.succeeded()).isEmpty();
        assertThat(noneFound.skipped()).hasSize(1);
        assertThat(SkipReason.NOT_FOUND.wire()).isEqualTo("notFound");
        assertThat(SkipReason.TAG_LIMIT.wire()).isEqualTo("tagLimit");
        assertThat(SkipReason.IN_USE.wire()).isEqualTo("inUse");

        when(store.lockLive(space, List.of(full))).thenReturn(Map.of(full, live(full)));
        when(store.spaceLabels(space, List.of("Sale"))).thenReturn(Map.of("Sale", "Sale"));
        when(store.tagStates(List.of(full), "Sale"))
                .thenReturn(Map.of(full, new TagState(AssetMutationStore.MAX_TAGS, false)));
        BulkResult noneTagged = mutations.bulk(space, caller, new Bulk(List.of(full), Action.TAG, "Sale", false));
        assertThat(noneTagged.succeeded()).isEmpty();
        verify(store, never()).insertTag(any(), anyCollection(), any());

        UUID untagged = UUID.randomUUID();
        when(store.lockLive(space, List.of(untagged))).thenReturn(Map.of(untagged, live(untagged)));
        when(store.tagStates(List.of(untagged), "Sale")).thenReturn(Map.of());
        BulkResult noExistingTags = mutations.bulk(space, caller,
                new Bulk(List.of(untagged), Action.TAG, "Sale", false));
        assertThat(noExistingTags.succeeded()).containsExactly(untagged);

        when(store.lockLive(space, List.of(busy))).thenReturn(Map.of(busy, live(busy)));
        AssetUser user = new AssetUser(UUID.randomUUID(), "brand", "Brand");
        when(usage.usersOf(space, List.of(busy))).thenReturn(Map.of(busy, List.of(user)));
        BulkResult allBusy = mutations.bulk(space, caller, new Bulk(List.of(busy), Action.TRASH, null, false));
        assertThat(allBusy.succeeded()).isEmpty();
        assertThat(allBusy.skipped().get(0).entities()).containsExactly(user);
        verify(store, never()).markTrashed(any(), anyCollection(), any());
    }
}

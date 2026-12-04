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
import com.flowcortex.asset.infrastructure.AssetMutationStore;
import com.flowcortex.asset.infrastructure.AssetMutationStore.LiveAsset;
import com.flowcortex.asset.infrastructure.AssetMutationStore.TagState;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.trash.api.TrashBin;
import java.util.List;
import java.util.Map;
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
}

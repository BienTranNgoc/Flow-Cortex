package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.AssetUsage;
import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.asset.domain.SourceType;
import com.flowcortex.asset.infrastructure.AssetTrashStore;
import com.flowcortex.asset.infrastructure.AssetTrashStore.TrashedAsset;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class AssetTrashProviderTest {

    private final AssetTrashStore store = mock(AssetTrashStore.class);
    private final AssetUsage usage = mock(AssetUsage.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final AssetTrashProvider provider = new AssetTrashProvider(store, usage, events);

    private final UUID owner = UUID.randomUUID();
    private final UUID space = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();

    private TrashItemRef ref(String itemId) {
        return new TrashItemRef("asset", itemId, owner);
    }

    private TrashedAsset trashed(String source) {
        return new TrashedAsset(id, space, source, UUID.randomUUID(), "bucket", "key");
    }

    @Test
    void registryReadsAreAllowedOutsideATransaction() {
        assertThat(provider.type()).isEqualTo("asset");
        assertThat(provider.purgeRank()).isEqualTo(100);
        assertThat(provider.remindsBeforeExpiry()).isFalse();
    }

    @Test
    void restoreOfAMalformedOrMissingItemIsGone() {
        assertThat(provider.restore(ref("not-a-uuid"))).isInstanceOf(RestoreOutcome.Gone.class);
        assertThat(provider.restore(ref(id.toString().toUpperCase()))).isInstanceOf(RestoreOutcome.Gone.class);
        when(store.restore(id, owner)).thenReturn(false);
        assertThat(provider.restore(ref(id.toString()))).isInstanceOf(RestoreOutcome.Gone.class);
    }

    @Test
    void restoreClearsTheTrashMark() {
        when(store.restore(id, owner)).thenReturn(true);
        assertThat(provider.restore(ref(id.toString()))).isInstanceOf(RestoreOutcome.Restored.class);
    }

    @Test
    void purgeOfAMissingItemIsGone() {
        when(store.lockTrashed(id, owner)).thenReturn(Optional.empty());
        assertThat(provider.purge(ref(id.toString()))).isInstanceOf(PurgeOutcome.Gone.class);
        assertThat(provider.purge(ref("x"))).isInstanceOf(PurgeOutcome.Gone.class);
        verify(store, never()).delete(any());
    }

    @Test
    void purgeIsBlockedWhileAnEntityUsesTheAsset() {
        TrashedAsset asset = trashed("upload");
        when(store.lockTrashed(id, owner)).thenReturn(Optional.of(asset));
        when(usage.usersOf(space, List.of(id))).thenReturn(Map.of(id, List.of(new AssetUser(id, "h", "n"))));
        assertThat(provider.purge(ref(id.toString()))).isEqualTo(new PurgeOutcome.Blocked(AssetTrashProvider.IN_USE));
        verify(store, never()).delete(any());
    }

    @Test
    void purgeIsBlockedWhileRegistrationIsPending() {
        TrashedAsset asset = trashed("run");
        when(store.lockTrashed(id, owner)).thenReturn(Optional.of(asset));
        when(usage.usersOf(space, List.of(id))).thenReturn(Map.of());
        when(store.registrationPending(asset.runId(), SourceType.RUN_OUTPUTS)).thenReturn(true);
        assertThat(provider.purge(ref(id.toString())))
                .isEqualTo(new PurgeOutcome.Blocked(AssetTrashProvider.REGISTERING));
        verify(store, never()).delete(any());
    }

    @Test
    void purgeOfAnUploadDeletesTheRowAndReleasesTheCopy() {
        when(store.lockTrashed(id, owner)).thenReturn(Optional.of(trashed("upload")));
        when(usage.usersOf(space, List.of(id))).thenReturn(Map.of());
        assertThat(provider.purge(ref(id.toString()))).isInstanceOf(PurgeOutcome.Purged.class);
        verify(store).delete(id);
        verify(events).publishEvent(new AssetFileReleaseRequested(id, "bucket", "key"));
    }

    @Test
    void purgeOfADirectUploadReleasesItsFileAndAsksNothingOfTheRegistry() {
        TrashedAsset asset = new TrashedAsset(id, space, "library", null, "bucket", "key");
        when(store.lockTrashed(id, owner)).thenReturn(Optional.of(asset));
        when(usage.usersOf(space, List.of(id))).thenReturn(Map.of());
        assertThat(provider.purge(ref(id.toString()))).isInstanceOf(PurgeOutcome.Purged.class);
        verify(store).delete(id);
        verify(events).publishEvent(new AssetFileReleaseRequested(id, "bucket", "key"));
        verify(store, never()).registrationPending(any(), any());
    }

    @Test
    void purgeOfARunAssetDeletesTheRowAndKeepsTheFile() {
        TrashedAsset asset = trashed("run");
        when(store.lockTrashed(id, owner)).thenReturn(Optional.of(asset));
        when(usage.usersOf(space, List.of(id))).thenReturn(Map.of());
        assertThat(provider.purge(ref(id.toString()))).isInstanceOf(PurgeOutcome.Purged.class);
        verify(store).delete(id);
        verify(events, never()).publishEvent(any(Object.class));
    }
}

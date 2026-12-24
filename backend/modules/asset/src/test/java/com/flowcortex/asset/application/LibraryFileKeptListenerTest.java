package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.infrastructure.SpaceAssetStore;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.StoredDriveFile;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LibraryFileKeptListenerTest {

    private final SpaceAssetStore store = mock(SpaceAssetStore.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final LibraryFileKeptListener listener = new LibraryFileKeptListener(store, media);
    private final UUID asset = UUID.randomUUID();
    private final StoredDriveFile file = new StoredDriveFile("media", "drive/s/a", "a", "application/pdf", 40L,
            "document");

    @Test
    void confirmsTheFileOfARowThatExists() {
        when(store.lockLibraryFile(asset)).thenReturn(Optional.of(file));

        listener.on(new LibraryFileKept(asset));

        verify(media).confirmDriveFile(file);
    }

    @Test
    void skipsAPurgedRow() {
        when(store.lockLibraryFile(asset)).thenReturn(Optional.empty());

        listener.on(new LibraryFileKept(asset));

        verifyNoInteractions(media);
    }

    @Test
    void letsAStoreFailureEscapeSoThePublicationIsRetried() {
        when(store.lockLibraryFile(asset)).thenReturn(Optional.of(file));
        MediaStoreUnavailableException down = new MediaStoreUnavailableException("down", null);
        doThrow(down).when(media).confirmDriveFile(file);

        assertThatThrownBy(() -> listener.on(new LibraryFileKept(asset))).isSameAs(down);
    }
}

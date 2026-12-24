package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.flowcortex.media.api.RegistrableMedia;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssetFileReleaseListenerTest {

    private final RegistrableMedia media = mock(RegistrableMedia.class);
    private final AssetFileReleaseListener listener = new AssetFileReleaseListener(media);

    @Test
    void releasesRunInputForEvent() {
        AssetFileReleaseRequested event = new AssetFileReleaseRequested(UUID.randomUUID(), "media", "inputs/a.png");

        listener.on(event);

        verify(media).releaseRunInput("media", "inputs/a.png");
    }

    @Test
    void releasesALibraryFileByItsKey() {
        listener.on(new AssetFileReleaseRequested(UUID.randomUUID(), "media", "drive/s/a"));

        verify(media).releaseLibraryFile("media", "drive/s/a");
        verify(media, never()).releaseRunInput("media", "drive/s/a");
    }

    @Test
    void swallowsIllegalArgumentRejectionSoPublicationCompletes() {
        AssetFileReleaseRequested event = new AssetFileReleaseRequested(UUID.randomUUID(), "media", "other/a.png");
        doThrow(new IllegalArgumentException("not a run input")).when(media).releaseRunInput("media", "other/a.png");

        assertThatCode(() -> listener.on(event)).doesNotThrowAnyException();
    }
}

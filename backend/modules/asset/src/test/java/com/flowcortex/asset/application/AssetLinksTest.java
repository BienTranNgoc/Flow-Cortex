package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.infrastructure.AssetLibraryQueries;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.AssetRow;
import com.flowcortex.asset.infrastructure.AssetMissingMarks;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.AssetFiles.Disposition;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AssetLinksTest {

    private final AssetLibraryQueries queries = mock(AssetLibraryQueries.class);
    private final AssetMissingMarks marks = mock(AssetMissingMarks.class);
    private final AssetFiles files = mock(AssetFiles.class);
    private final AssetLinks links = new AssetLinks(queries, marks, files);

    private final UUID spaceId = UUID.randomUUID();
    private final UUID assetId = UUID.randomUUID();

    private AssetRow row(Instant missingAt) {
        return new AssetRow(assetId, "video", "Launch Clip", "run", "video/mp4", 4096L,
                Instant.parse("2026-11-10T10:00:00Z"), UUID.randomUUID(), UUID.randomUUID(), "WF",
                false, missingAt, "media", "k/clip.mp4");
    }

    @Test
    void downloadUrlSignsAttachmentAndLeavesCleanRowUnchanged() {
        AssetFileLink expected = new AssetFileLink("https://dl.example/clip", Instant.parse("2026-11-11T12:00:00Z"));
        when(queries.one(spaceId, assetId)).thenReturn(Optional.of(row(null)));
        when(files.serves("media")).thenReturn(true);
        when(files.probe("media", "k/clip.mp4")).thenReturn(OptionalLong.of(4096L));
        when(files.sign(eq("media"), eq("k/clip.mp4"), eq(Disposition.ATTACHMENT), eq("Launch Clip.mp4"), eq("video/mp4")))
                .thenReturn(expected);

        AssetFileLink actual = links.downloadUrl(spaceId, assetId.toString());

        assertThat(actual).isEqualTo(expected);
        verify(marks, never()).markGone(any(), any());
        verify(marks, never()).clear(any(), any());
    }

    @Test
    void viewUrlClearsMissingMarkWhenFileReappears() {
        AssetFileLink expected = new AssetFileLink("https://view.example/clip", Instant.parse("2026-11-11T12:00:00Z"));
        when(queries.one(spaceId, assetId)).thenReturn(Optional.of(row(Instant.parse("2026-11-10T11:00:00Z"))));
        when(files.serves("media")).thenReturn(true);
        when(files.probe("media", "k/clip.mp4")).thenReturn(OptionalLong.of(4096L));
        when(files.sign(eq("media"), eq("k/clip.mp4"), eq(Disposition.INLINE), eq("Launch Clip.mp4"), eq("video/mp4")))
                .thenReturn(expected);

        AssetFileLink actual = links.viewUrl(spaceId, assetId.toString());

        assertThat(actual).isEqualTo(expected);
        verify(marks).clear(assetId, spaceId);
    }

    @Test
    void malformedOrUnknownAssetThrowsNotFound() {
        when(queries.one(spaceId, assetId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> links.downloadUrl(spaceId, "bad-id")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> links.viewUrl(spaceId, assetId.toString())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void unservedBucketThrows503WithoutMarkingMissing() {
        when(queries.one(spaceId, assetId)).thenReturn(Optional.of(row(null)));
        when(files.serves("media")).thenReturn(false);

        assertThatThrownBy(() -> links.downloadUrl(spaceId, assetId.toString()))
                .isInstanceOf(LocalizedStatusException.class)
                .extracting(e -> ((LocalizedStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(marks, never()).markGone(any(), any());
    }

    @Test
    void storeUnavailableDuringProbeThrows503WithoutMarkingMissing() {
        when(queries.one(spaceId, assetId)).thenReturn(Optional.of(row(null)));
        when(files.serves("media")).thenReturn(true);
        when(files.probe("media", "k/clip.mp4"))
                .thenThrow(new MediaStoreUnavailableException("timeout", new RuntimeException()));

        assertThatThrownBy(() -> links.viewUrl(spaceId, assetId.toString()))
                .isInstanceOf(LocalizedStatusException.class)
                .extracting(e -> ((LocalizedStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(marks, never()).markGone(any(), any());
    }

    @Test
    void missingObjectMarksAssetGoneAndThrows410() {
        when(queries.one(spaceId, assetId)).thenReturn(Optional.of(row(null)));
        when(files.serves("media")).thenReturn(true);
        when(files.probe("media", "k/clip.mp4")).thenReturn(OptionalLong.empty());

        assertThatThrownBy(() -> links.downloadUrl(spaceId, assetId.toString()))
                .isInstanceOf(LocalizedStatusException.class)
                .extracting(e -> ((LocalizedStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.GONE);
        verify(marks).markGone(assetId, spaceId);
    }
}

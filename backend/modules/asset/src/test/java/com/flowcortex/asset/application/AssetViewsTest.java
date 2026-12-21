package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.application.AssetViews.Item;
import com.flowcortex.asset.infrastructure.AssetLibraryQueries.AssetRow;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.AssetFiles.Disposition;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssetViewsTest {

    private final AssetFiles files = mock(AssetFiles.class);
    private final AssetViews views = new AssetViews(files);

    private static AssetRow row(String kind, Instant missingAt) {
        return new AssetRow(UUID.randomUUID(), kind, "Banner", "run", "image/png", 512L,
                Instant.parse("2026-11-10T10:00:00Z"), UUID.randomUUID(), UUID.randomUUID(), "WF",
                true, missingAt, "media", "k/img.png");
    }

    @Test
    void signsThumbnailForPresentImage() {
        AssetRow asset = row("image", null);
        when(files.sign(eq("media"), eq("k/img.png"), eq(Disposition.INLINE), any(), eq("image/png")))
                .thenReturn(new AssetFileLink("https://cdn.example/img", Instant.parse("2026-11-11T12:00:00Z")));

        Item item = views.item(asset, List.of("Brand"));

        assertThat(item.thumbnailUrl()).isEqualTo("https://cdn.example/img");
        assertThat(item.missing()).isFalse();
        assertThat(item.favorite()).isTrue();
    }

    @Test
    void omitsThumbnailForNonImageOrMissingImage() {
        Item video = views.item(row("video", null), List.of());
        Item missingImage = views.item(row("image", Instant.parse("2026-11-10T12:00:00Z")), List.of());

        assertThat(video.thumbnailUrl()).isNull();
        assertThat(missingImage.thumbnailUrl()).isNull();
        assertThat(missingImage.missing()).isTrue();
        verifyNoInteractions(files);
    }

    @Test
    void returnsNullThumbnailWhenSigningRejectsBucket() {
        AssetRow asset = row("image", null);
        when(files.sign(eq("media"), eq("k/img.png"), eq(Disposition.INLINE), any(), eq("image/png")))
                .thenThrow(new IllegalArgumentException("bad bucket"));

        Item item = views.item(asset, List.of());

        assertThat(item.thumbnailUrl()).isNull();
    }
}

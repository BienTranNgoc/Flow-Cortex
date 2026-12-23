package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.infrastructure.CoverImageQueries;
import com.flowcortex.asset.infrastructure.CoverImageQueries.CoverImage;
import com.flowcortex.workflow.api.CoverImages.Cover;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CoverImagesImplTest {

    private final CoverImageQueries images = mock(CoverImageQueries.class);
    private final AssetViews views = mock(AssetViews.class);
    private final CoverImagesImpl covers = new CoverImagesImpl(images, views);

    @Test
    void onlyAnImageOfTheNamedOwnerGetsALinkAndItsTitleStaysOut() {
        UUID owner = UUID.randomUUID();
        UUID mine = UUID.randomUUID();
        UUID theirs = UUID.randomUUID();
        when(images.live(List.of(mine, theirs))).thenReturn(List.of(
                new CoverImage(mine, owner, "image/png", "media", "k1"),
                new CoverImage(theirs, UUID.randomUUID(), "image/png", "media", "k2")));
        when(views.signedThumbnail(mine, "cover", "image/png", "media", "k1")).thenReturn("https://signed");

        assertThat(covers.links(List.of(new Cover(owner, mine), new Cover(owner, theirs))))
                .hasSize(1).containsEntry(new Cover(owner, mine), "https://signed");
    }
}

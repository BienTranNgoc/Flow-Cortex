package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.SpaceAssetSummary;
import com.flowcortex.asset.infrastructure.SpaceAssetStore;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SpaceAssetsImplTest {

    @Test
    void delegatesFindInSpaceToStore() {
        SpaceAssetStore store = mock(SpaceAssetStore.class);
        SpaceAssetsImpl service = new SpaceAssetsImpl(store);
        UUID spaceId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        SpaceAssetSummary summary = new SpaceAssetSummary(assetId, "image", "Logo", "image/png");
        when(store.findInSpace(spaceId, List.of(assetId))).thenReturn(List.of(summary));

        assertThat(service.findInSpace(spaceId, List.of(assetId))).containsExactly(summary);
    }
}

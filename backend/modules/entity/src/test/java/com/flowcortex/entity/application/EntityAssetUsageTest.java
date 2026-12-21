package com.flowcortex.entity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.entity.infrastructure.EntityStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntityAssetUsageTest {

    private final EntityStore store = mock(EntityStore.class);
    private final EntityAssetUsage usage = new EntityAssetUsage(store);

    @Test
    void delegatesAndRejectsNulls() {
        UUID spaceId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        Map<UUID, List<AssetUser>> expected = Map.of(assetId, List.of(new AssetUser(UUID.randomUUID(), "nodi", "Nodi")));
        when(store.assetUsers(spaceId, List.of(assetId))).thenReturn(expected);

        assertThat(usage.usersOf(spaceId, List.of(assetId))).isSameAs(expected);
        assertThatThrownBy(() -> usage.usersOf(null, List.of(assetId))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> usage.usersOf(spaceId, null)).isInstanceOf(NullPointerException.class);
    }
}

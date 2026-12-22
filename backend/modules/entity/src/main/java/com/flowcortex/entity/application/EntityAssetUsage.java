package com.flowcortex.entity.application;

import com.flowcortex.asset.api.AssetUsage;
import com.flowcortex.asset.api.AssetUser;
import com.flowcortex.entity.infrastructure.EntityStore;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Answers the asset module's question "which entities still name this asset" from the entity parts. */
@Service
class EntityAssetUsage implements AssetUsage {

    private final EntityStore store;

    EntityAssetUsage(EntityStore store) {
        this.store = store;
    }

    @Override
    public Map<UUID, List<AssetUser>> usersOf(UUID spaceId, Collection<UUID> assetIds) {
        Objects.requireNonNull(spaceId, "spaceId");
        Objects.requireNonNull(assetIds, "assetIds");
        return store.assetUsers(spaceId, assetIds);
    }
}

package com.flowcortex.asset.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tells the asset module which entities of a space still name an asset, without the asset module reading the
 * entity tables. The entity module implements it.
 */
public interface AssetUsage {

    /**
     * Returns, for each asset among {@code assetIds} that a part of an entity of the space names, the entities
     * naming it, ordered by entity name then id. An entity in the Trash still counts. An asset nobody names is
     * absent from the map; no ids gives an empty map.
     */
    Map<UUID, List<AssetUser>> usersOf(UUID spaceId, Collection<UUID> assetIds);
}

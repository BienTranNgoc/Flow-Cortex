package com.flowcortex.asset.application;

import com.flowcortex.asset.api.AssetUser;
import java.util.List;

/** A delete was refused because entities still name the asset; the route answers 409 with these entities. */
public class AssetInUse extends RuntimeException {

    private final transient List<AssetUser> entities;

    public AssetInUse(List<AssetUser> entities) {
        super("asset.inUse");
        this.entities = List.copyOf(entities);
    }

    public List<AssetUser> entities() {
        return entities;
    }
}

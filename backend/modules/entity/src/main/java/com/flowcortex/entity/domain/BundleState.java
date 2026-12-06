package com.flowcortex.entity.domain;

import java.util.List;
import java.util.UUID;

/**
 * The bundle part of an entity as stored: its scene class with source and confidence, descriptor, cover and ordered
 * items. Name, handle, tags and category are not part of it.
 */
public record BundleState(SceneClass sceneClass, MachineSource sceneClassSource, Double sceneClassConfidence,
        Boolean isProduct, Descriptor descriptor, UUID coverItemId, List<BundleItem> items) {

    public BundleState {
        items = items == null ? List.of() : List.copyOf(items);
    }
}

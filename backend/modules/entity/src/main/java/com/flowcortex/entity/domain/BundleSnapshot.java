package com.flowcortex.entity.domain;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The editable content of an entity at one version in the bundle model: what a version row stores and what a diff or a
 * restore compares. Holds ids and text only, never a URL or bytes. Items are kept in position order and without the
 * face flag, which no version records. {@code tags} are labels, {@code categoryLabel} may be {@code null}.
 */
public record BundleSnapshot(
        String name,
        String handle,
        List<String> tags,
        String categoryLabel,
        UUID coverItemId,
        SceneClass sceneClass,
        MachineSource sceneClassSource,
        Double sceneClassConfidence,
        Boolean isProduct,
        Descriptor descriptor,
        List<BundleItem> items) {

    /** The {@code v} a stored bundle snapshot carries; a stored snapshot without it is the kind model's. */
    public static final int VERSION = 2;

    public BundleSnapshot {
        tags = tags == null ? List.of() : List.copyOf(tags);
        items = items == null ? List.of() : items.stream()
                .sorted(Comparator.comparingInt(BundleItem::sort))
                .map(BundleSnapshot::withoutFaceFlag)
                .toList();
    }

    private static BundleItem withoutFaceFlag(BundleItem item) {
        return new BundleItem(item.id(), item.valueType(), item.sort(), item.label(), item.function(),
                item.functionSource(), item.functionConfidence(), item.machineCaption(), item.assetId(), item.text(),
                item.mention(), item.isVoice(), null);
    }

    public BundleSnapshot withItems(List<BundleItem> newItems) {
        return new BundleSnapshot(name, handle, tags, categoryLabel, coverItemId, sceneClass, sceneClassSource,
                sceneClassConfidence, isProduct, descriptor, newItems);
    }

    public BundleSnapshot withCoverItemId(UUID newCoverItemId) {
        return new BundleSnapshot(name, handle, tags, categoryLabel, newCoverItemId, sceneClass, sceneClassSource,
                sceneClassConfidence, isProduct, descriptor, items);
    }
}

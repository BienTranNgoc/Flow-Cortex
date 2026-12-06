package com.flowcortex.entity.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What restoring an older version writes: the snapshot to store as the next version and the asset items of the older
 * version whose asset is no longer listable, so cannot come back.
 */
public record BundleRestorePlan(BundleSnapshot next, List<BundleItem> droppedItems) {

    /**
     * The target's content with its asset items limited to {@code listableAssetIds}, kept items renumbered from 0 in the
     * target's order and a cover that was dropped cleared. Text items always stay.
     */
    public static BundleRestorePlan of(BundleSnapshot target, Set<UUID> listableAssetIds) {
        List<BundleItem> kept = new ArrayList<>();
        List<BundleItem> dropped = new ArrayList<>();
        for (BundleItem item : target.items()) {
            if (item.valueType().isAsset() && !listableAssetIds.contains(item.assetId())) {
                dropped.add(item);
            } else {
                kept.add(item.withSort(kept.size()));
            }
        }
        boolean coverKept = kept.stream().anyMatch(item -> item.id().equals(target.coverItemId()));
        BundleSnapshot next = target.withItems(kept).withCoverItemId(coverKept ? target.coverItemId() : null);
        return new BundleRestorePlan(next, List.copyOf(dropped));
    }
}

package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The next snapshot a restore writes from an older version, and the asset items it cannot carry over. */
class BundleRestorePlanTest {

    private static final UUID TEXT = id(1);
    private static final UUID FRONT = id(2);
    private static final UUID SIDE = id(3);
    private static final UUID BACK = id(4);
    private static final UUID FRONT_ASSET = id(12);
    private static final UUID SIDE_ASSET = id(13);
    private static final UUID BACK_ASSET = id(14);

    private static UUID id(int n) {
        return new UUID(0, n);
    }

    private static BundleItem image(UUID id, int sort, String label, UUID assetId) {
        return new BundleItem(id, ValueType.IMAGE, sort, label, "hero", MachineSource.AI_INFERRED, 0.82, "Áo trắng",
                assetId, null, null, null, null);
    }

    private static BundleItem text(UUID id, int sort) {
        return new BundleItem(id, ValueType.TEXT, sort, "Giá", "selling_text", MachineSource.USER_CONFIRMED, null, null,
                null, "199k", true, null, null);
    }

    private static BundleSnapshot target() {
        Descriptor descriptor = new Descriptor(Map.of("shape", "tròn"), "Một vật", MachineSource.USER_CONFIRMED, null,
                Instant.parse("2026-11-27T10:00:00Z"), true);
        return new BundleSnapshot("Nodi cũ", "nodi-cu", List.of("Sale"), "Đồ uống", FRONT, SceneClass.OBJECT,
                MachineSource.USER_CONFIRMED, null, true, descriptor,
                List.of(text(TEXT, 0), image(FRONT, 1, "Trước", FRONT_ASSET), image(SIDE, 2, null, SIDE_ASSET),
                        image(BACK, 3, "Sau", BACK_ASSET)));
    }

    @Test
    void anAssetItemWhoseAssetIsGoneIsDroppedAndReported() {
        BundleRestorePlan plan = BundleRestorePlan.of(target(), Set.of(FRONT_ASSET, BACK_ASSET));

        assertThat(plan.next().items()).extracting(BundleItem::id).containsExactly(TEXT, FRONT, BACK);
        assertThat(plan.droppedItems()).extracting(BundleItem::id).containsExactly(SIDE);
        assertThat(plan.droppedItems()).extracting(BundleItem::valueType).containsExactly(ValueType.IMAGE);
        assertThat(plan.droppedItems()).extracting(BundleItem::label).containsOnlyNulls();
    }

    @Test
    void aDroppedCoverClearsTheCover() {
        BundleRestorePlan plan = BundleRestorePlan.of(target(), Set.of(SIDE_ASSET, BACK_ASSET));

        assertThat(plan.next().coverItemId()).isNull();
        assertThat(plan.droppedItems()).extracting(BundleItem::id).containsExactly(FRONT);
        assertThat(plan.droppedItems().get(0).label()).isEqualTo("Trước");
    }

    @Test
    void aKeptCoverStays() {
        BundleRestorePlan plan = BundleRestorePlan.of(target(), Set.of(FRONT_ASSET));

        assertThat(plan.next().coverItemId()).isEqualTo(FRONT);
    }

    @Test
    void textItemsAreAlwaysKept() {
        BundleRestorePlan plan = BundleRestorePlan.of(target(), Set.of());

        assertThat(plan.next().items()).extracting(BundleItem::id).containsExactly(TEXT);
        assertThat(plan.droppedItems()).extracting(BundleItem::id).containsExactly(FRONT, SIDE, BACK);
    }

    @Test
    void keptItemsAreRenumberedFromZeroInTheSnapshotsOrder() {
        BundleRestorePlan plan = BundleRestorePlan.of(target(), Set.of(BACK_ASSET));

        assertThat(plan.next().items()).extracting(BundleItem::id).containsExactly(TEXT, BACK);
        assertThat(plan.next().items()).extracting(BundleItem::sort).containsExactly(0, 1);
    }

    @Test
    void restoreCarriesNameHandleTagsCategoryClassDescriptorAndTheMachineValues() {
        BundleSnapshot snapshot = target();

        BundleRestorePlan plan = BundleRestorePlan.of(snapshot, Set.of(FRONT_ASSET, SIDE_ASSET, BACK_ASSET));

        assertThat(plan.droppedItems()).isEmpty();
        assertThat(plan.next()).isEqualTo(snapshot);
        BundleItem front = plan.next().items().get(1);
        assertThat(front.functionSource()).isEqualTo(MachineSource.AI_INFERRED);
        assertThat(front.functionConfidence()).isEqualTo(0.82);
        assertThat(front.machineCaption()).isEqualTo("Áo trắng");
    }
}

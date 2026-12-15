package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.entity.domain.BundleChanges.Change;
import com.flowcortex.entity.domain.BundleChanges.ChangeContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What differs between two bundle snapshots, as the change codes a version records. */
class BundleChangesTest {

    private static final UUID T1 = id(1);
    private static final UUID I1 = id(2);
    private static final UUID I2 = id(3);
    private static final UUID NEW_TEXT = id(4);
    private static final UUID NEW_IMAGE = id(5);
    private static final UUID ASSET_1 = id(11);
    private static final UUID ASSET_2 = id(12);
    private static final UUID ASSET_NEW = id(13);
    private static final ChangeContext NONE = new ChangeContext(Set.of(), false, false);

    private static UUID id(int n) {
        return new UUID(0, n);
    }

    private static BundleItem image(UUID id, int sort, String label, String function, UUID assetId) {
        MachineSource source = function == null ? null : MachineSource.USER_CONFIRMED;
        return new BundleItem(id, ValueType.IMAGE, sort, label, function, source, null, null, assetId, null, null, null,
                null);
    }

    private static BundleItem text(UUID id, int sort, String label, String value) {
        return new BundleItem(id, ValueType.TEXT, sort, label, null, null, null, null, null, value, true, null, null);
    }

    private static BundleSnapshot snapshot(List<BundleItem> items) {
        return new BundleSnapshot("Nodi", "nodi", List.of("Mùa Hè"), "Đồ uống", null, SceneClass.OBJECT,
                MachineSource.USER_CONFIRMED, null, true, null, items);
    }

    private static BundleSnapshot base() {
        return snapshot(List.of(text(T1, 0, "Giá", "199k"), image(I1, 1, "Mặt trước", "hero", ASSET_1),
                image(I2, 2, null, "detail", ASSET_2)));
    }

    private static List<String> codes(List<Change> changes) {
        return changes.stream().map(Change::code).toList();
    }

    private static BundleSnapshot withItems(BundleSnapshot snapshot, BundleItem... items) {
        return snapshot.withItems(List.of(items));
    }

    @Test
    void identicalSnapshotsHaveNoChange() {
        assertThat(BundleChanges.diff(base(), base(), NONE)).isEmpty();
    }

    @Test
    void itemChangesAreSummarisedRemovedFirstThenByNewOrder() {
        BundleSnapshot next = withItems(base(),
                image(I1, 0, "Mặt sau", "hero", ASSET_1),
                text(NEW_TEXT, 1, null, "Giá 199k"),
                image(NEW_IMAGE, 2, null, null, ASSET_NEW));

        List<Change> changes = BundleChanges.diff(base(), next, NONE);

        assertThat(codes(changes)).containsExactly("itemRemoved", "itemRemoved", "itemRelabeled", "itemAdded", "itemAdded");
        assertThat(changes.get(0).valueType()).isEqualTo(ValueType.TEXT);
        assertThat(changes.get(0).label()).isEqualTo("Giá");
        assertThat(changes.get(1).valueType()).isEqualTo(ValueType.IMAGE);
        assertThat(changes.get(1).label()).isNull();
        assertThat(changes.get(2).label()).isEqualTo("Mặt sau");
        assertThat(changes.get(3).valueType()).isEqualTo(ValueType.TEXT);
        assertThat(changes.get(4).valueType()).isEqualTo(ValueType.IMAGE);
    }

    @Test
    void aReplacedTextWithTheSameLabelIsOneTextChanged() {
        BundleSnapshot next = withItems(base(), text(NEW_TEXT, 0, "Giá", "299k"),
                image(I1, 1, "Mặt trước", "hero", ASSET_1), image(I2, 2, null, "detail", ASSET_2));

        List<Change> changes = BundleChanges.diff(base(), next, NONE);

        assertThat(codes(changes)).containsExactly("textChanged");
        assertThat(changes.get(0).label()).isEqualTo("Giá");
    }

    @Test
    void aReplacedImageWithTheSameLabelIsOneItemChanged() {
        BundleSnapshot next = withItems(base(), text(T1, 0, "Giá", "199k"),
                image(NEW_IMAGE, 1, "Mặt trước", "hero", ASSET_NEW), image(I2, 2, null, "detail", ASSET_2));

        List<Change> changes = BundleChanges.diff(base(), next, NONE);

        assertThat(codes(changes)).containsExactly("itemChanged");
        assertThat(changes.get(0).valueType()).isEqualTo(ValueType.IMAGE);
        assertThat(changes.get(0).label()).isEqualTo("Mặt trước");
    }

    @Test
    void unlabelledItemsAreNeverPairedAsAReplacement() {
        BundleSnapshot next = withItems(base(), text(T1, 0, "Giá", "199k"), image(I1, 1, "Mặt trước", "hero", ASSET_1),
                image(NEW_IMAGE, 2, null, "detail", ASSET_NEW));

        assertThat(codes(BundleChanges.diff(base(), next, NONE))).containsExactly("itemRemoved", "itemAdded");
    }

    @Test
    void aReplacementOfAnotherValueTypeOrLabelIsRemovedAndAdded() {
        BundleSnapshot next = withItems(base(), text(NEW_TEXT, 0, "Giá bán", "199k"),
                image(I1, 1, "Mặt trước", "hero", ASSET_1), image(I2, 2, null, "detail", ASSET_2));

        assertThat(codes(BundleChanges.diff(base(), next, NONE))).containsExactly("itemRemoved", "itemAdded");
    }

    @Test
    void aMentionFlipOnAKeptTextIsItemChanged() {
        BundleItem muted = new BundleItem(T1, ValueType.TEXT, 0, "Giá", null, null, null, null, null, "199k", false, null,
                null);
        BundleSnapshot next = withItems(base(), muted, image(I1, 1, "Mặt trước", "hero", ASSET_1),
                image(I2, 2, null, "detail", ASSET_2));

        List<Change> changes = BundleChanges.diff(base(), next, NONE);

        assertThat(codes(changes)).containsExactly("itemChanged");
        assertThat(changes.get(0).label()).isEqualTo("Giá");
    }

    @Test
    void aPureReorderIsItemsReorderedOnly() {
        BundleSnapshot next = withItems(base(), image(I2, 0, null, "detail", ASSET_2), text(T1, 1, "Giá", "199k"),
                image(I1, 2, "Mặt trước", "hero", ASSET_1));

        assertThat(codes(BundleChanges.diff(base(), next, NONE))).containsExactly("itemsReordered");
    }

    @Test
    void aReorderAlongsideAnotherItemChangeIsStillRecorded() {
        BundleSnapshot next = withItems(base(), image(I2, 0, null, "detail", ASSET_2),
                image(I1, 1, "Sau", "hero", ASSET_1), text(NEW_TEXT, 2, null, "Giá 199k"));

        assertThat(codes(BundleChanges.diff(base(), next, NONE))).containsExactly(
                "itemRemoved", "itemRelabeled", "itemAdded", "itemsReordered");
    }

    @Test
    void removingAnItemFromTheMiddleIsNotAReorder() {
        BundleSnapshot next = withItems(base(), text(T1, 0, "Giá", "199k"), image(I2, 1, null, "detail", ASSET_2));

        assertThat(codes(BundleChanges.diff(base(), next, NONE))).containsExactly("itemRemoved");
    }

    @Test
    void functionSetIsRecordedOnlyForTheIdsOfTheContext() {
        BundleItem detail = image(I1, 1, "Mặt trước", "detail", ASSET_1);
        BundleSnapshot next = withItems(base(), text(T1, 0, "Giá", "199k"), detail, image(I2, 2, null, "detail", ASSET_2));

        assertThat(BundleChanges.diff(base(), next, NONE)).isEmpty();

        List<Change> changes = BundleChanges.diff(base(), next, new ChangeContext(Set.of(I1), false, false));
        assertThat(codes(changes)).containsExactly("functionSet");
        assertThat(changes.get(0).function()).isEqualTo("detail");
        assertThat(changes.get(0).label()).isEqualTo("Mặt trước");
    }

    @Test
    void renameHandleAndTagsAreSeparateCodes() {
        BundleSnapshot next = new BundleSnapshot("Nodi VN", "nodi-vn", List.of("Mùa Hè", "Sale"), "Đồ uống", null,
                SceneClass.OBJECT, MachineSource.USER_CONFIRMED, null, true, null, base().items());

        List<Change> changes = BundleChanges.diff(base(), next, NONE);

        assertThat(codes(changes)).containsExactly("renamed", "handleChanged", "tagsChanged");
        assertThat(changes.get(2).added()).containsExactly("Sale");
        assertThat(changes.get(2).removed()).isEmpty();
    }

    @Test
    void tagOrderAndSpellingOfTheSameKeyDoNotCount() {
        BundleSnapshot before = new BundleSnapshot("Nodi", "nodi", List.of("Mùa Hè", "Sale"), null, null, null, null, null,
                null, null, List.of());
        BundleSnapshot after = new BundleSnapshot("Nodi", "nodi", List.of("sale", "mua he"), null, null, null, null, null,
                null, null, List.of());

        assertThat(BundleChanges.diff(before, after, NONE)).isEmpty();
    }

    @Test
    void tagsChangedListsRemovedLabelsToo() {
        BundleSnapshot next = new BundleSnapshot("Nodi", "nodi", List.of("Tết"), "Đồ uống", null, SceneClass.OBJECT,
                MachineSource.USER_CONFIRMED, null, true, null, base().items());

        List<Change> changes = BundleChanges.diff(base(), next, NONE);

        assertThat(changes).hasSize(1);
        assertThat(changes.get(0).added()).containsExactly("Tết");
        assertThat(changes.get(0).removed()).containsExactly("Mùa Hè");
    }

    @Test
    void coverChangedWhenTheCoverMoves() {
        BundleSnapshot covered = base().withCoverItemId(I1);
        BundleSnapshot moved = base().withCoverItemId(I2);

        assertThat(codes(BundleChanges.diff(covered, moved, NONE))).containsExactly("coverChanged");
        assertThat(codes(BundleChanges.diff(covered, base(), NONE))).containsExactly("coverChanged");
    }

    @Test
    void sceneClassSetNeedsTheContextFlagAndADifference() {
        BundleSnapshot location = new BundleSnapshot("Nodi", "nodi", List.of("Mùa Hè"), "Đồ uống", null,
                SceneClass.LOCATION, MachineSource.USER_CONFIRMED, null, null, null, base().items());
        ChangeContext set = new ChangeContext(Set.of(), true, false);

        assertThat(BundleChanges.diff(base(), location, NONE)).isEmpty();
        List<Change> changes = BundleChanges.diff(base(), location, set);
        assertThat(codes(changes)).containsExactly("sceneClassSet");
        assertThat(changes.get(0).sceneClass()).isEqualTo(SceneClass.LOCATION);
        assertThat(BundleChanges.diff(base(), base(), set)).isEmpty();
    }

    @Test
    void aSourceChangeAloneCountsAsSceneClassSet() {
        BundleSnapshot inferred = new BundleSnapshot("Nodi", "nodi", List.of("Mùa Hè"), "Đồ uống", null, SceneClass.OBJECT,
                MachineSource.AI_INFERRED, 0.8, true, null, base().items());

        assertThat(codes(BundleChanges.diff(inferred, base(), new ChangeContext(Set.of(), true, false))))
                .containsExactly("sceneClassSet");
    }

    @Test
    void categoryClearedCountsAsChanged() {
        BundleSnapshot cleared = new BundleSnapshot("Nodi", "nodi", List.of("Mùa Hè"), null, null, SceneClass.OBJECT,
                MachineSource.USER_CONFIRMED, null, true, null, base().items());

        assertThat(codes(BundleChanges.diff(base(), cleared, NONE))).containsExactly("categoryChanged");
        assertThat(codes(BundleChanges.diff(cleared, base(), NONE))).containsExactly("categoryChanged");
    }

    @Test
    void descriptorEditedNeedsTheContextFlagAndIgnoresKeyOrder() {
        Instant at = Instant.parse("2026-11-27T10:00:00Z");
        Map<String, String> ab = new LinkedHashMap<>();
        ab.put("hair", "đen");
        ab.put("gender", "female");
        Map<String, String> ba = new LinkedHashMap<>();
        ba.put("gender", "female");
        ba.put("hair", "đen");
        BundleSnapshot one = descriptor(new Descriptor(ab, "Một cô gái", MachineSource.USER_CONFIRMED, null, at, true));
        BundleSnapshot same = descriptor(new Descriptor(ba, "Một cô gái", MachineSource.USER_CONFIRMED, null, at, true));
        BundleSnapshot other = descriptor(new Descriptor(ba, "Một cô gái tóc đen", MachineSource.USER_CONFIRMED, null, at,
                true));
        ChangeContext edited = new ChangeContext(Set.of(), false, true);

        assertThat(BundleChanges.diff(one, same, edited)).isEmpty();
        assertThat(BundleChanges.diff(one, other, NONE)).isEmpty();
        assertThat(codes(BundleChanges.diff(one, other, edited))).containsExactly("descriptorEdited");
        assertThat(codes(BundleChanges.diff(base(), one, edited))).containsExactly("descriptorEdited");
    }

    private static BundleSnapshot descriptor(Descriptor descriptor) {
        return new BundleSnapshot("Nodi", "nodi", List.of("Mùa Hè"), "Đồ uống", null, SceneClass.OBJECT,
                MachineSource.USER_CONFIRMED, null, true, descriptor, base().items());
    }

    @Test
    void codesComeInFixedOrder() {
        Descriptor descriptor = new Descriptor(Map.of("shape", "tròn"), "Một vật", MachineSource.USER_CONFIRMED, null,
                Instant.parse("2026-11-27T10:00:00Z"), true);
        List<BundleItem> items = new ArrayList<>(base().items());
        items.set(1, image(I1, 1, "Sau", "hero", ASSET_1));
        BundleSnapshot next = new BundleSnapshot("Khác", "khac", List.of("Sale"), null, I1, SceneClass.STYLE,
                MachineSource.USER_CONFIRMED, null, null, descriptor, items);

        assertThat(codes(BundleChanges.diff(base(), next, new ChangeContext(Set.of(), true, true)))).containsExactly(
                "itemRelabeled", "renamed", "handleChanged", "tagsChanged", "coverChanged", "sceneClassSet",
                "categoryChanged", "descriptorEdited");
    }

    @Test
    void createdMigratedAndRestoredCarryTheirOwnShape() {
        assertThat(Change.created().code()).isEqualTo("created");
        assertThat(Change.migrated().code()).isEqualTo("migrated");
        Change restored = Change.restored(2);
        assertThat(restored.code()).isEqualTo("restored");
        assertThat(restored.from()).isEqualTo(2);
        assertThat(Change.created().from()).isNull();
    }

    @Test
    void snapshotsEqualWhateverTheOrderOfTheKeysTheyWereReadIn() {
        Instant at = Instant.parse("2026-11-27T10:00:00Z");
        Map<String, String> ab = new LinkedHashMap<>();
        ab.put("a", "1");
        ab.put("b", "2");
        Map<String, String> ba = new LinkedHashMap<>();
        ba.put("b", "2");
        ba.put("a", "1");

        assertThat(descriptor(new Descriptor(ab, "s", MachineSource.AI_INFERRED, "m", at, false)))
                .isEqualTo(descriptor(new Descriptor(ba, "s", MachineSource.AI_INFERRED, "m", at, false)));
    }

    @Test
    void aSnapshotKeepsItsItemsInPositionOrderAndNeverCarriesTheFaceFlag() {
        BundleItem seen = new BundleItem(I1, ValueType.IMAGE, 1, null, null, null, null, null, ASSET_1, null, null, null,
                true);
        BundleSnapshot shuffled = withItems(base(), seen, text(T1, 0, "Giá", "199k"));

        assertThat(shuffled.items()).extracting(BundleItem::id).containsExactly(T1, I1);
        assertThat(shuffled.items()).extracting(BundleItem::faceDetected).containsOnlyNulls();
    }
}

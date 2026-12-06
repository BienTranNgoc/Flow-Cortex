package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.entity.domain.BundlePatchInput.DescriptorInput;
import com.flowcortex.entity.domain.BundleRules.ItemError;
import com.flowcortex.entity.domain.BundleRules.NewPlan;
import com.flowcortex.entity.domain.BundleRules.PatchPlan;
import com.flowcortex.entity.domain.BundleRules.RefusedKey;
import com.flowcortex.entity.domain.BundleRules.Violation;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Planning a create or an edit: the planned bundle, or every refusal at once and never the refused value. */
class BundleRulesTest {

    private static final UUID IMG_A = id(1);
    private static final UUID IMG_B = id(2);
    private static final UUID AUDIO = id(3);
    private static final UUID FOREIGN_IMG = id(9);
    private static final Map<UUID, String> KINDS = Map.of(IMG_A, "image", IMG_B, "image", AUDIO, "audio");
    private static final ItemFunctionCatalog CATALOG = ItemFunctionCatalogTest.seed();
    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    private static final UUID I1 = id(101);
    private static final UUID I2 = id(102);
    private static final UUID T1 = id(103);
    private static final UUID A1 = id(104);

    private static UUID id(int n) {
        return new UUID(0, n);
    }

    private static ItemInput asset(UUID assetId) {
        return new ItemInput(null, assetId, null, false, null, false, null, null, null);
    }

    private static ItemInput text(String value) {
        return new ItemInput(null, null, value, false, null, false, null, null, null);
    }

    private static ItemInput keep(UUID id) {
        return new ItemInput(id, null, null, false, null, false, null, null, null);
    }

    private static ItemInput blank() {
        return new ItemInput(null, null, null, false, null, false, null, null, null);
    }

    private static ItemInput labelled(ItemInput in, String label) {
        return new ItemInput(in.id(), in.assetId(), in.text(), true, label, in.functionSet(), in.function(), in.mention(),
                in.isVoice());
    }

    private static ItemInput functioned(ItemInput in, String function) {
        return new ItemInput(in.id(), in.assetId(), in.text(), in.labelSet(), in.label(), true, function, in.mention(),
                in.isVoice());
    }

    private static ItemInput flagged(ItemInput in, Boolean mention, Boolean isVoice) {
        return new ItemInput(in.id(), in.assetId(), in.text(), in.labelSet(), in.label(), in.functionSet(),
                in.function(), mention, isVoice);
    }

    private static NewBundleInput create(ItemInput... items) {
        return new NewBundleInput(Set.of(), null, null, Arrays.asList(items), null);
    }

    private static NewBundleInput createClassed(String sceneClass, Boolean isProduct, ItemInput... items) {
        return new NewBundleInput(Set.of(), sceneClass, isProduct, Arrays.asList(items), null);
    }

    private static NewPlan planNew(NewBundleInput input) {
        return BundleRules.planNew(input, CATALOG, KINDS);
    }

    private static Violation refusedNew(NewBundleInput input) {
        try {
            BundleRules.planNew(input, CATALOG, KINDS);
        } catch (Violation violation) {
            return violation;
        }
        throw new AssertionError("expected the create to be refused");
    }

    private static List<ItemError> itemErrors(NewBundleInput input) {
        return refusedNew(input).itemErrors();
    }

    private static ItemError error(int index, ItemErrorCode code) {
        return new ItemError(index, code);
    }

    // --- create -------------------------------------------------------------------------------------------------

    @Test
    void assetAndTextItemsAreTypedAndOrdered() {
        NewPlan plan = planNew(create(flagged(asset(AUDIO), null, true), labelled(text(" Cotton 100% "), "Chất liệu")));

        assertThat(plan.items()).hasSize(2);
        BundleItem voice = plan.items().get(0);
        assertThat(voice.valueType()).isEqualTo(ValueType.AUDIO);
        assertThat(voice.assetId()).isEqualTo(AUDIO);
        assertThat(voice.isVoice()).isTrue();
        assertThat(voice.mention()).isNull();
        assertThat(voice.sort()).isZero();
        assertThat(voice.id()).isNull();
        BundleItem note = plan.items().get(1);
        assertThat(note.valueType()).isEqualTo(ValueType.TEXT);
        assertThat(note.text()).isEqualTo("Cotton 100%");
        assertThat(note.label()).isEqualTo("Chất liệu");
        assertThat(note.mention()).isTrue();
        assertThat(note.assetId()).isNull();
        assertThat(note.sort()).isEqualTo(1);
    }

    @Test
    void imageTakesItsAssetKindAndNoFlagDefault() {
        BundleItem image = planNew(create(asset(IMG_A))).items().getFirst();

        assertThat(image.valueType()).isEqualTo(ValueType.IMAGE);
        assertThat(image.mention()).isNull();
        assertThat(image.isVoice()).isNull();
        assertThat(planNew(create(asset(AUDIO))).items().getFirst().isVoice()).isFalse();
    }

    @Test
    void textIsNfcTrimmed() {
        String decomposed = Normalizer.normalize("  Áo thun trắng ", Normalizer.Form.NFD);

        assertThat(planNew(create(text(decomposed))).items().getFirst().text()).isEqualTo("Áo thun trắng");
    }

    @Test
    void labelIsCollapsedAndBlankIsNone() {
        assertThat(planNew(create(labelled(text("a"), "  Mặt   trước "))).items().getFirst().label())
                .isEqualTo("Mặt trước");
        assertThat(planNew(create(labelled(text("a"), "   "))).items().getFirst().label()).isNull();
        assertThat(planNew(create(labelled(text("a"), null))).items().getFirst().label()).isNull();
        assertThat(itemErrors(create(labelled(text("a"), "x".repeat(61))))).containsExactly(
                error(0, ItemErrorCode.LABEL_INVALID));
        assertThat(planNew(create(labelled(text("a"), "x".repeat(60)))).items()).hasSize(1);
    }

    @Test
    void everyBrokenItemIsReported() {
        NewBundleInput input = create(asset(FOREIGN_IMG), text("  "),
                new ItemInput(null, IMG_A, "x", false, null, false, null, null, null), blank());

        Violation violation = refusedNew(input);

        assertThat(violation.itemErrors()).containsExactly(error(0, ItemErrorCode.ASSET_NOT_FOUND),
                error(1, ItemErrorCode.TEXT_EMPTY), error(2, ItemErrorCode.VALUE_AMBIGUOUS),
                error(3, ItemErrorCode.VALUE_MISSING));
        assertThat(violation.errors()).containsEntry("items", "entity.items.assetNotFound");
    }

    @Test
    void flagsApplyToTheirValueTypeOnly() {
        assertThat(itemErrors(create(flagged(asset(IMG_A), true, null), flagged(text("a"), null, true)))).containsExactly(
                error(0, ItemErrorCode.MENTION_NOT_APPLICABLE), error(1, ItemErrorCode.IS_VOICE_NOT_APPLICABLE));
        assertThat(planNew(create(flagged(text("a"), false, null))).items().getFirst().mention()).isFalse();
    }

    @Test
    void sixtyOneItemsAreTooMany() {
        ItemInput[] items = IntStream.range(0, 61).mapToObj(i -> text("t" + i)).toArray(ItemInput[]::new);

        Violation violation = refusedNew(create(items));

        assertThat(violation.errors()).containsEntry("items", "entity.items.tooMany");
        assertThat(violation.itemErrors()).isEmpty();
        assertThat(planNew(create(Arrays.copyOf(items, 60))).items()).hasSize(60);
    }

    @Test
    void textOverFourThousandCodePointsIsTooLong() {
        assertThat(planNew(create(text("😀".repeat(4_000)))).items()).hasSize(1);
        assertThat(itemErrors(create(text("😀".repeat(4_001))))).containsExactly(error(0, ItemErrorCode.TEXT_TOO_LONG));
    }

    @Test
    void sameAssetTwiceIsADuplicateOnTheSecond() {
        assertThat(itemErrors(create(asset(IMG_A), asset(IMG_B), asset(IMG_A)))).containsExactly(
                error(2, ItemErrorCode.DUPLICATE_ASSET));
    }

    @Test
    void signedUrlAndDataUriInTextAreInvalidAndNeverQuoted() {
        String url = "https://cdn.example/a.png?X-Amz-Signature=secret123";
        String dataUri = "data:image/png;base64,AAAA";

        Violation violation = refusedNew(create(text(url), text(dataUri), text("nul\0byte")));

        assertThat(violation.itemErrors()).containsExactly(error(0, ItemErrorCode.TEXT_INVALID),
                error(1, ItemErrorCode.TEXT_INVALID), error(2, ItemErrorCode.TEXT_INVALID));
        assertThat(violation.getMessage()).doesNotContain("secret123", "AAAA");
        assertThat(violation.errors().values()).noneMatch(key -> key.contains("secret123"));
        assertThat(planNew(create(text("Metadata: cotton 100%"))).items().getFirst().text())
                .isEqualTo("Metadata: cotton 100%");
    }

    @Test
    void signedUrlInALabelIsInvalid() {
        assertThat(itemErrors(create(labelled(text("a"), "x-amz-credential")))).containsExactly(
                error(0, ItemErrorCode.LABEL_INVALID));
    }

    @Test
    void kindFieldsAndPartsAreRefusedByKey() {
        NewBundleInput input = new NewBundleInput(Set.of(RefusedKey.KIND, RefusedKey.FIELDS, RefusedKey.PARTS), null, null,
                List.of(), null);

        assertThat(refusedNew(input).errors()).containsOnly(Map.entry("kind", "entity.kind.notAccepted"),
                Map.entry("fields", "entity.fields.notAccepted"), Map.entry("parts", "entity.parts.notAccepted"));
    }

    @Test
    void coverDefaultsToTheFirstImage() {
        NewPlan plan = planNew(create(text("t"), asset(AUDIO), asset(IMG_A), asset(IMG_B)));

        assertThat(plan.coverIndex()).isEqualTo(2);
        assertThat(planNew(create(text("t"), asset(AUDIO))).coverIndex()).isNull();
        assertThat(planNew(new NewBundleInput(Set.of(), null, null, null, null)).items()).isEmpty();
    }

    @Test
    void coverIndexNamesAnImageEntry() {
        List<ItemInput> items = List.of(text("t"), asset(AUDIO), asset(IMG_A), asset(IMG_B));

        assertThat(planNew(new NewBundleInput(Set.of(), null, null, items, 3)).coverIndex()).isEqualTo(3);
        for (int notImage : new int[] {0, 1, 4, -1}) {
            assertThat(refusedNew(new NewBundleInput(Set.of(), null, null, items, notImage)).errors())
                    .containsEntry("coverItemId", "entity.coverItemId.invalid");
        }
        assertThat(refusedNew(new NewBundleInput(Set.of(), null, null, null, 0)).errors())
                .containsEntry("coverItemId", "entity.coverItemId.invalid");
    }

    @Test
    void sceneClassIsStoredAsConfirmedByTheMember() {
        NewPlan plan = planNew(createClassed("object", true, asset(IMG_A)));

        assertThat(plan.sceneClass()).isEqualTo(SceneClass.OBJECT);
        assertThat(plan.sceneClassSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(plan.isProduct()).isTrue();
        NewPlan none = planNew(create(asset(IMG_A)));
        assertThat(none.sceneClass()).isNull();
        assertThat(none.sceneClassSource()).isNull();
        assertThat(none.isProduct()).isNull();
    }

    @Test
    void unknownClassIsRefused() {
        assertThat(refusedNew(createClassed("animal", null)).errors()).containsOnly(
                Map.entry("sceneClass", "entity.sceneClass.invalid"));
        assertThat(refusedNew(createClassed("Object", null)).errors()).containsKey("sceneClass");
        assertThat(refusedNew(createClassed("animal", true)).errors()).doesNotContainKey("isProduct");
    }

    @Test
    void productFlagNeedsTheObjectClass() {
        assertThat(refusedNew(createClassed("brand", true)).errors()).containsOnly(
                Map.entry("isProduct", "entity.isProduct.notApplicable"));
        assertThat(refusedNew(createClassed(null, false)).errors()).containsKey("isProduct");
        assertThat(planNew(createClassed("object", false)).isProduct()).isFalse();
    }

    @Test
    void functionIsCheckedAgainstTheRequestedClass() {
        BundleItem face = planNew(createClassed("character", null, functioned(asset(IMG_A), "face"))).items().getFirst();
        assertThat(face.function()).isEqualTo("face");
        assertThat(face.functionSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(face.functionConfidence()).isNull();

        assertThat(itemErrors(createClassed("character", null, functioned(asset(IMG_A), "hero")))).containsExactly(
                error(0, ItemErrorCode.FUNCTION_CLASS_MISMATCH));
        assertThat(itemErrors(create(functioned(text("a"), "face")))).containsExactly(
                error(0, ItemErrorCode.FUNCTION_UNKNOWN));
        assertThat(planNew(create(functioned(asset(IMG_A), "hero"))).items().getFirst().function()).isEqualTo("hero");
    }

    @Test
    void itemWithAnIdAndNoValueIsMissingAValue() {
        assertThat(itemErrors(create(keep(I1)))).containsExactly(error(0, ItemErrorCode.VALUE_MISSING));
    }

    @Test
    void requestCannotCarryMachineValues() {
        assertThat(Arrays.stream(ItemInput.class.getRecordComponents()).map(c -> c.getName()))
                .doesNotContain("functionConfidence", "machineCaption", "functionSource", "faceDetected");
    }

    // --- edit ---------------------------------------------------------------------------------------------------

    private static BundleItem image(UUID id, int sort, UUID asset) {
        return new BundleItem(id, ValueType.IMAGE, sort, null, null, null, null, null, asset, null, null, null, null);
    }

    private static BundleItem machineImage() {
        return new BundleItem(I1, ValueType.IMAGE, 0, "Trước", "hero", MachineSource.AI_INFERRED, 0.82, "Áo trắng", IMG_A,
                null, null, null, true);
    }

    private static BundleItem note(UUID id, int sort) {
        return new BundleItem(id, ValueType.TEXT, sort, "Giá", null, null, null, null, null, "199k", true, null, null);
    }

    private static BundleItem sound(UUID id, int sort) {
        return new BundleItem(id, ValueType.AUDIO, sort, null, null, null, null, null, AUDIO, null, null, false, null);
    }

    private static BundleState state(SceneClass sceneClass, UUID cover, BundleItem... items) {
        MachineSource source = sceneClass == null ? null : MachineSource.AI_INFERRED;
        Boolean isProduct = sceneClass == SceneClass.OBJECT ? Boolean.TRUE : null;
        return new BundleState(sceneClass, source, sceneClass == null ? null : 0.9, isProduct, null, cover,
                Arrays.asList(items));
    }

    private static BundleState objectState() {
        return state(SceneClass.OBJECT, I1, machineImage(), image(I2, 1, IMG_B), note(T1, 2), sound(A1, 3));
    }

    private static BundlePatchInput patch(ItemInput... items) {
        return new BundlePatchInput(Set.of(), false, null, false, null, null, false, null, Arrays.asList(items));
    }

    private static BundlePatchInput patchClass(boolean classSet, String sceneClass, boolean productSet, Boolean isProduct) {
        return new BundlePatchInput(Set.of(), classSet, sceneClass, productSet, isProduct, null, false, null, null);
    }

    private static BundlePatchInput patchCover(UUID coverItemId) {
        return new BundlePatchInput(Set.of(), false, null, false, null, null, true, coverItemId, null);
    }

    private static BundlePatchInput patchDescriptor(DescriptorInput descriptor) {
        return new BundlePatchInput(Set.of(), false, null, false, null, descriptor, false, null, null);
    }

    private static BundlePatchInput patchNothing() {
        return new BundlePatchInput(Set.of(), false, null, false, null, null, false, null, null);
    }

    private static PatchPlan planPatch(BundlePatchInput input, BundleState current) {
        return BundleRules.planPatch(input, current, CATALOG, KINDS, NOW);
    }

    private static Violation refusedPatch(BundlePatchInput input, BundleState current) {
        try {
            BundleRules.planPatch(input, current, CATALOG, KINDS, NOW);
        } catch (Violation violation) {
            return violation;
        }
        throw new AssertionError("expected the edit to be refused");
    }

    private static DescriptorInput descriptor(String sentence, Map<String, Object> fields) {
        return new DescriptorInput(fields, sentence, false);
    }

    private static Map<String, Object> fields(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static BundleState character(Descriptor descriptor) {
        return new BundleState(SceneClass.CHARACTER, MachineSource.USER_CONFIRMED, null, null, descriptor, null, List.of());
    }

    @Test
    void keptItemsKeepIdsAndEveryStoredValue() {
        PatchPlan plan = planPatch(patch(keep(I2), labelled(keep(I1), "Sau"), text("Giá 199k")), objectState());

        List<BundleItem> items = plan.state().items();
        assertThat(items).hasSize(3);
        assertThat(items.get(0)).isEqualTo(image(I2, 0, IMG_B));
        assertThat(items.get(1)).isEqualTo(machineImage().withLabel("Sau").withSort(1));
        assertThat(items.get(2).id()).isNull();
        assertThat(items.get(2).text()).isEqualTo("Giá 199k");
        assertThat(items.get(2).sort()).isEqualTo(2);
        assertThat(plan.functionSetIds()).isEmpty();
    }

    @Test
    void absentItemsKeepTheItems() {
        PatchPlan plan = planPatch(patchNothing(), objectState());

        assertThat(plan.state()).isEqualTo(objectState());
        assertThat(plan.sceneClassSet()).isFalse();
        assertThat(plan.descriptorEdited()).isFalse();
    }

    @Test
    void valueOnAKeptItemIsAmbiguous() {
        ItemInput withText = new ItemInput(I1, null, "x", false, null, false, null, null, null);
        ItemInput withAsset = new ItemInput(I2, IMG_B, null, false, null, false, null, null, null);

        assertThat(refusedPatch(patch(withText, withAsset), objectState()).itemErrors()).containsExactly(
                error(0, ItemErrorCode.VALUE_AMBIGUOUS), error(1, ItemErrorCode.VALUE_AMBIGUOUS));
    }

    @Test
    void itemOfAnotherEntityIsNotFoundAndARepeatedIdIsAmbiguous() {
        assertThat(refusedPatch(patch(keep(id(777)), keep(I1), keep(I1)), objectState()).itemErrors()).containsExactly(
                error(0, ItemErrorCode.ITEM_NOT_FOUND), error(2, ItemErrorCode.VALUE_AMBIGUOUS));
    }

    @Test
    void keptAssetAndANewEntryOfTheSameAssetAreADuplicate() {
        assertThat(refusedPatch(patch(keep(I1), asset(IMG_A)), objectState()).itemErrors()).containsExactly(
                error(1, ItemErrorCode.DUPLICATE_ASSET));
    }

    @Test
    void absentKeepsAndNullClearsLabelAndFunction() {
        PatchPlan kept = planPatch(patch(keep(I1)), objectState());
        assertThat(kept.state().items().getFirst()).isEqualTo(machineImage());
        assertThat(kept.functionSetIds()).isEmpty();

        PatchPlan cleared = planPatch(patch(functioned(labelled(keep(I1), null), null)), objectState());
        BundleItem item = cleared.state().items().getFirst();
        assertThat(item.label()).isNull();
        assertThat(item.function()).isNull();
        assertThat(item.functionSource()).isNull();
        assertThat(item.functionConfidence()).isNull();
        assertThat(item.machineCaption()).isEqualTo("Áo trắng");
        assertThat(item.faceDetected()).isTrue();
        assertThat(cleared.functionSetIds()).containsExactly(I1);
    }

    @Test
    void functionSetOnAKeptItemIsRecordedAndConfirmed() {
        PatchPlan plan = planPatch(patch(functioned(keep(I1), "detail")), objectState());

        BundleItem item = plan.state().items().getFirst();
        assertThat(item.function()).isEqualTo("detail");
        assertThat(item.functionSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(item.functionConfidence()).isNull();
        assertThat(item.machineCaption()).isEqualTo("Áo trắng");
        assertThat(plan.functionSetIds()).containsExactly(I1);
        assertThat(planPatch(patch(functioned(keep(I1), "hero")), objectState()).functionSetIds()).containsExactly(I1);
    }

    @Test
    void functionSetOnAKeptItemFollowsTheResultingClass() {
        assertThat(refusedPatch(patch(functioned(keep(I1), "face")), objectState()).itemErrors()).containsExactly(
                error(0, ItemErrorCode.FUNCTION_CLASS_MISMATCH));
        assertThat(refusedPatch(patch(functioned(keep(T1), "hero")), objectState()).itemErrors()).containsExactly(
                error(0, ItemErrorCode.FUNCTION_UNKNOWN));
        BundlePatchInput toCharacter = new BundlePatchInput(Set.of(), true, "character", false, null, null, false, null,
                List.of(functioned(keep(I1), "face")));
        assertThat(planPatch(toCharacter, objectState()).state().items().getFirst().function()).isEqualTo("face");
    }

    @Test
    void keptFunctionIsNotCheckedAgainWhenTheClassChanges() {
        PatchPlan plan = planPatch(patchClass(true, "style", false, null), objectState());

        assertThat(plan.state().items().getFirst().function()).isEqualTo("hero");
    }

    @Test
    void flagsOnAKeptItemFollowItsValueType() {
        PatchPlan plan = planPatch(patch(flagged(keep(T1), false, null), flagged(keep(A1), null, true)), objectState());
        assertThat(plan.state().items().get(0).mention()).isFalse();
        assertThat(plan.state().items().get(1).isVoice()).isTrue();
        assertThat(refusedPatch(patch(flagged(keep(I1), true, null), flagged(keep(T1), null, true)), objectState())
                .itemErrors()).containsExactly(error(0, ItemErrorCode.MENTION_NOT_APPLICABLE),
                error(1, ItemErrorCode.IS_VOICE_NOT_APPLICABLE));
    }

    @Test
    void coverFollowsItsItem() {
        assertThat(planPatch(patch(keep(I1), keep(I2)), objectState()).state().coverItemId()).isEqualTo(I1);
        assertThat(planPatch(patch(keep(I2)), objectState()).state().coverItemId()).isNull();
        assertThat(planPatch(patch(), objectState()).state().coverItemId()).isNull();
        assertThat(planPatch(patchNothing(), objectState()).state().coverItemId()).isEqualTo(I1);
    }

    @Test
    void coverItemIdNamesAnImageItemOfTheResultingList() {
        assertThat(planPatch(patchCover(I2), objectState()).state().coverItemId()).isEqualTo(I2);
        assertThat(planPatch(patchCover(null), objectState()).state().coverItemId()).isNull();
        for (UUID notImage : new UUID[] {A1, T1, id(777)}) {
            assertThat(refusedPatch(patchCover(notImage), objectState()).errors())
                    .containsEntry("coverItemId", "entity.coverItemId.invalid");
        }
        BundlePatchInput removedWithItems = new BundlePatchInput(Set.of(), false, null, false, null, null, true, I2,
                List.of(keep(I1)));
        assertThat(refusedPatch(removedWithItems, objectState()).errors()).containsKey("coverItemId");
    }

    @Test
    void classSetByTheMemberIsConfirmed() {
        PatchPlan plan = planPatch(patchClass(true, "location", false, null), objectState());

        BundleState next = plan.state();
        assertThat(next.sceneClass()).isEqualTo(SceneClass.LOCATION);
        assertThat(next.sceneClassSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(next.sceneClassConfidence()).isNull();
        assertThat(plan.sceneClassSet()).isTrue();
    }

    @Test
    void leavingObjectClearsTheProductFlag() {
        BundleState next = planPatch(patchClass(true, "style", false, null), objectState()).state();

        assertThat(next.sceneClass()).isEqualTo(SceneClass.STYLE);
        assertThat(next.isProduct()).isNull();
    }

    @Test
    void sameObjectClassKeepsTheProductFlagAndConfirmsTheSource() {
        BundleState next = planPatch(patchClass(true, "object", false, null), objectState()).state();

        assertThat(next.isProduct()).isTrue();
        assertThat(next.sceneClassSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(next.sceneClassConfidence()).isNull();
    }

    @Test
    void nullClassClearsClassSourceConfidenceAndFlag() {
        BundleState next = planPatch(patchClass(true, null, false, null), objectState()).state();

        assertThat(next.sceneClass()).isNull();
        assertThat(next.sceneClassSource()).isNull();
        assertThat(next.sceneClassConfidence()).isNull();
        assertThat(next.isProduct()).isNull();
    }

    @Test
    void productFlagIsSetOnTheResultingObjectClass() {
        PatchPlan plan = planPatch(patchClass(false, null, true, false), objectState());
        assertThat(plan.state().isProduct()).isFalse();
        assertThat(plan.state().sceneClassSource()).isEqualTo(MachineSource.AI_INFERRED);
        assertThat(plan.sceneClassSet()).isTrue();
        assertThat(planPatch(patchClass(false, null, true, null), objectState()).state().isProduct()).isNull();
        assertThat(planPatch(patchClass(true, "object", true, true), state(null, null)).state().isProduct()).isTrue();
    }

    @Test
    void productFlagOnAnotherClassIsRefused() {
        assertThat(refusedPatch(patchClass(true, "brand", true, true), objectState()).errors()).containsOnly(
                Map.entry("isProduct", "entity.isProduct.notApplicable"));
        assertThat(refusedPatch(patchClass(false, null, true, true), state(SceneClass.STYLE, null)).errors())
                .containsKey("isProduct");
    }

    @Test
    void unknownClassOnEditIsRefused() {
        assertThat(refusedPatch(patchClass(true, "animal", false, null), objectState()).errors()).containsOnly(
                Map.entry("sceneClass", "entity.sceneClass.invalid"));
    }

    @Test
    void kindFieldsAndPartsAreRefusedOnEdit() {
        BundlePatchInput input = new BundlePatchInput(Set.of(RefusedKey.KIND), false, null, false, null, null, false, null,
                null);

        assertThat(refusedPatch(input, objectState()).errors()).containsOnly(
                Map.entry("kind", "entity.kind.notAccepted"));
    }

    @Test
    void descriptorOfACharacterIsStoredAsEditedByTheMember() {
        DescriptorInput input = descriptor("  Cô gái tóc ngắn ", fields("hair", "tóc ngắn", "gender", "female"));

        PatchPlan plan = planPatch(patchDescriptor(input), character(null));

        Descriptor stored = plan.state().descriptor();
        assertThat(stored.fields()).containsOnly(Map.entry("hair", "tóc ngắn"), Map.entry("gender", "female"));
        assertThat(stored.sentence()).isEqualTo("Cô gái tóc ngắn");
        assertThat(stored.edited()).isTrue();
        assertThat(stored.source()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(stored.model()).isNull();
        assertThat(stored.at()).isEqualTo(NOW);
        assertThat(plan.descriptorEdited()).isTrue();
    }

    @Test
    void descriptorKeepsItsSourceAndModelAndReplacesTheFields() {
        Descriptor machine = new Descriptor(Map.of("hair", "đen", "outfit", "áo"), "Một người", MachineSource.AI_INFERRED,
                "vision-1", Instant.parse("2026-11-01T00:00:00Z"), false);

        PatchPlan plan = planPatch(patchDescriptor(descriptor(null, fields("hair", "ngắn"))), character(machine));

        Descriptor stored = plan.state().descriptor();
        assertThat(stored.fields()).containsOnly(Map.entry("hair", "ngắn"));
        assertThat(stored.sentence()).isEqualTo("Một người");
        assertThat(stored.source()).isEqualTo(MachineSource.AI_INFERRED);
        assertThat(stored.model()).isEqualTo("vision-1");
        assertThat(stored.edited()).isTrue();
        assertThat(stored.at()).isEqualTo(NOW);
    }

    @Test
    void blankFieldValueDropsTheKey() {
        Descriptor current = new Descriptor(Map.of("hair", "đen"), "Một người", MachineSource.USER_CONFIRMED, null,
                Instant.parse("2026-11-01T00:00:00Z"), true);

        Descriptor stored = planPatch(patchDescriptor(descriptor(null, fields("hair", "   ", "outfit", "áo"))),
                character(current)).state().descriptor();

        assertThat(stored.fields()).containsOnly(Map.entry("outfit", "áo"));
    }

    @Test
    void descriptorEditThatChangesNothingStaysAsItWas() {
        Descriptor current = new Descriptor(Map.of("hair", "đen"), "Một người", MachineSource.USER_CONFIRMED, null,
                Instant.parse("2026-11-01T00:00:00Z"), true);

        PatchPlan plan = planPatch(patchDescriptor(descriptor("Một người", fields("hair", "đen"))), character(current));

        assertThat(plan.state().descriptor()).isSameAs(current);
        assertThat(plan.descriptorEdited()).isFalse();
    }

    @Test
    void nullDescriptorLeavesItUnchanged() {
        Descriptor current = new Descriptor(Map.of("hair", "đen"), "Một người", MachineSource.AI_INFERRED, "m",
                Instant.parse("2026-11-01T00:00:00Z"), false);

        PatchPlan plan = planPatch(patchNothing(), character(current));

        assertThat(plan.state().descriptor()).isSameAs(current);
        assertThat(plan.descriptorEdited()).isFalse();
    }

    @Test
    void emptyDescriptorEditOfAnEntityWithoutOneStoresNone() {
        PatchPlan plan = planPatch(patchDescriptor(descriptor(null, fields())), character(null));

        assertThat(plan.state().descriptor()).isNull();
        assertThat(plan.descriptorEdited()).isFalse();
    }

    @Test
    void descriptorRefusalsAreOneKey() {
        String longSentence = "x".repeat(301);
        List<DescriptorInput> refused = List.of(
                descriptor(null, fields("material", "gỗ")),
                descriptor(null, fields("gender", "other")),
                descriptor(null, fields("hair", 5)),
                descriptor(null, fields("hair", "x".repeat(121))),
                descriptor("dòng một\ndòng hai", null),
                descriptor(longSentence, null),
                descriptor("   ", null),
                descriptor("see x-amz-credential", null),
                descriptor(null, fields("hair", "https://h/?X-Amz-Signature=abc")),
                descriptor(null, fields("hair", "data:image/png;base64,AAAA")),
                descriptor("a b", null),
                new DescriptorInput(null, null, true));
        for (DescriptorInput input : refused) {
            assertThat(refusedPatch(patchDescriptor(input), character(null)).errors()).containsOnly(
                    Map.entry("descriptor", "entity.descriptor.invalid"));
        }
        assertThat(planPatch(patchDescriptor(descriptor("x".repeat(300), fields("hair", "x".repeat(120)))),
                character(null)).state().descriptor()).isNotNull();
    }

    @Test
    void descriptorKeysFollowTheResultingClass() {
        assertThat(refusedPatch(patchDescriptor(descriptor(null, fields("hair", "ngắn"))), objectState()).errors())
                .containsKey("descriptor");
        assertThat(planPatch(patchDescriptor(descriptor(null, fields("material", "gỗ"))), objectState()).state()
                .descriptor().fields()).containsEntry("material", "gỗ");
        BundlePatchInput toObject = new BundlePatchInput(Set.of(), true, "object", false, null,
                descriptor(null, fields("material", "gỗ")), false, null, null);
        assertThat(planPatch(toObject, character(null)).state().descriptor().fields()).containsEntry("material", "gỗ");
    }

    @Test
    void descriptorOfAnEntityWithoutClassTakesNoFields() {
        assertThat(refusedPatch(patchDescriptor(descriptor(null, fields("hair", "x"))), state(null, null)).errors())
                .containsKey("descriptor");
        assertThat(planPatch(patchDescriptor(descriptor("Một câu", null)), state(null, null)).state().descriptor()
                .sentence()).isEqualTo("Một câu");
    }

    @Test
    void everyFailureOfAnEditIsReportedTogether() {
        BundlePatchInput input = new BundlePatchInput(Set.of(), true, "animal", false, null,
                descriptor("a\nb", null), true, id(777), List.of(keep(id(555))));

        Violation violation = refusedPatch(input, objectState());

        assertThat(violation.errors().keySet()).containsExactlyInAnyOrder("sceneClass", "descriptor", "items",
                "coverItemId");
        assertThat(violation.itemErrors()).containsExactly(error(0, ItemErrorCode.ITEM_NOT_FOUND));
    }
}

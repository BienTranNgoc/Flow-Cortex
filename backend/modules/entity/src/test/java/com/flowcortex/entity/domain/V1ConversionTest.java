package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.entity.domain.V1Conversion.ConvertedBundle;
import com.flowcortex.entity.domain.V1Conversion.KindClass;
import com.flowcortex.entity.domain.V1Snapshot.Part;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The one mapping from a kind-model entity to a bundle: items, class, ids and what is skipped. */
class V1ConversionTest {

    private static final UUID ENTITY = id(1000);

    private static UUID id(int n) {
        return new UUID(0, n);
    }

    private static UUID nameId(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    private static V1Conversion.V1Part part(int n, String role, String label, int sort) {
        return new V1Conversion.V1Part(id(n), id(n + 500), role, label, sort);
    }

    private static ConvertedBundle convert(EntityKind kind, Map<String, Object> fields, V1Conversion.V1Part... parts) {
        return V1Conversion.convert(kind, fields, List.of(parts), ENTITY);
    }

    @Test
    void everyRoleGivesItsFunctionAndValueType() {
        ConvertedBundle bundle = convert(EntityKind.BRAND, Map.of(),
                part(1, "logo", null, 0), part(2, "product_photo", null, 1), part(3, "detail", null, 2),
                part(4, "back", null, 3), part(5, "worn", null, 4), part(6, "portrait", null, 5),
                part(7, "style", null, 6), part(8, "voice_sample", null, 7));

        assertThat(bundle.items()).extracting(BundleItem::function).containsExactly(
                "logo", "hero", "detail", "angles", "in_use", "face", "outfit", "voice");
        assertThat(bundle.items()).extracting(BundleItem::valueType).containsExactly(
                ValueType.IMAGE, ValueType.IMAGE, ValueType.IMAGE, ValueType.IMAGE, ValueType.IMAGE, ValueType.IMAGE,
                ValueType.IMAGE, ValueType.AUDIO);
        assertThat(bundle.items()).extracting(BundleItem::isVoice).containsExactly(
                null, null, null, null, null, null, null, true);
        assertThat(bundle.items()).extracting(BundleItem::functionSource).containsOnly(MachineSource.USER_CONFIRMED);
        assertThat(bundle.items()).extracting(BundleItem::functionConfidence).containsOnlyNulls();
    }

    @Test
    void rolesForAFunctionListTheRolesThatGiveIt() {
        assertThat(V1Conversion.rolesFor("hero")).containsExactly("product_photo");
        assertThat(V1Conversion.rolesFor("voice")).containsExactly("voice_sample");
        assertThat(V1Conversion.rolesFor("angles")).containsExactly("back");
        assertThat(V1Conversion.rolesFor("wing")).isEmpty();
        assertThat(V1Conversion.rolesFor(null)).isEmpty();
    }

    @Test
    void partsKeepTheirIdAssetAndLabelElseTheRoleLabelInSortOrder() {
        ConvertedBundle bundle = convert(EntityKind.PRODUCT, Map.of(),
                part(2, "back", null, 5), part(1, "product_photo", "Chính diện", 2));

        assertThat(bundle.items()).extracting(BundleItem::id).containsExactly(id(1), id(2));
        assertThat(bundle.items()).extracting(BundleItem::assetId).containsExactly(id(501), id(502));
        assertThat(bundle.items()).extracting(BundleItem::label).containsExactly("Chính diện", "Mặt sau");
        assertThat(bundle.items()).extracting(BundleItem::sort).containsExactly(0, 1);
    }

    @Test
    void aRoleWithoutATableRowStillConvertsAsAnImageWithoutFunction() {
        ConvertedBundle bundle = convert(EntityKind.PRODUCT, Map.of(), part(1, "hologram", "Lạ", 0));

        BundleItem item = bundle.items().get(0);
        assertThat(item.valueType()).isEqualTo(ValueType.IMAGE);
        assertThat(item.function()).isNull();
        assertThat(item.functionSource()).isNull();
        assertThat(item.label()).isEqualTo("Lạ");
    }

    @Test
    void brandFieldsBecomeTextItemsInTableOrder() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("dont", List.of("Nói quá"));
        fields.put("do", List.of("Ngắn gọn", "Thân thiện"));
        fields.put("colors", List.of("#ff0000", "#00ff00"));
        fields.put("audience", "Gen Z");
        fields.put("companyBio", "Cà phê");
        fields.put("voice", "Ấm áp");

        ConvertedBundle bundle = convert(EntityKind.BRAND, fields);

        assertThat(bundle.items()).extracting(BundleItem::function).containsExactly(
                "tone_text", "about_text", "audience_text", "palette", "rules_text", "rules_text");
        assertThat(bundle.items()).extracting(BundleItem::label).containsExactly(
                "Giọng thương hiệu", "Mô tả công ty", "Chân dung khách hàng", null, "Nên làm", "Không được");
        assertThat(bundle.items()).extracting(BundleItem::text).containsExactly(
                "Ấm áp", "Cà phê", "Gen Z", "#ff0000, #00ff00", "Ngắn gọn\nThân thiện", "Nói quá");
        assertThat(bundle.items()).extracting(BundleItem::valueType).containsOnly(ValueType.TEXT);
        assertThat(bundle.items()).extracting(BundleItem::mention).containsOnly(true);
        assertThat(bundle.items()).extracting(BundleItem::assetId).containsOnlyNulls();
        assertThat(bundle.items()).extracting(BundleItem::functionSource).containsOnly(MachineSource.USER_CONFIRMED);
    }

    @Test
    void productCharacterAndVoiceFieldsFollowTheirTables() {
        ConvertedBundle product = convert(EntityKind.PRODUCT, Map.of("fullName", "Áo thun", "description", "Cotton",
                "price", "199000", "highlights", "Mềm", "salesUrl", "https://nodi.vn/ao"));
        ConvertedBundle character = convert(EntityKind.CHARACTER, Map.of("description", "Cô gái", "voiceLabel", "Trầm"));
        ConvertedBundle voice = convert(EntityKind.VOICE, Map.of("label", "Giọng nữ miền Nam"));

        assertThat(product.items()).extracting(BundleItem::function).containsExactly(
                "name_text", "spec_text", "selling_text", "selling_text", "link_text");
        assertThat(product.items()).extracting(BundleItem::label).containsExactly(
                null, "Mô tả", "Giá", "Điểm nổi bật", null);
        assertThat(character.items()).extracting(BundleItem::function).containsExactly("look_text", "persona_text");
        assertThat(character.items()).extracting(BundleItem::label).containsExactly("Mô tả", "Giọng");
        assertThat(character.items()).extracting(BundleItem::text).containsExactly("Cô gái", "Trầm");
        assertThat(voice.items()).hasSize(1);
        assertThat(voice.items().get(0).function()).isNull();
        assertThat(voice.items().get(0).functionSource()).isNull();
        assertThat(voice.items().get(0).label()).isEqualTo("Giọng");
        assertThat(voice.items().get(0).text()).isEqualTo("Giọng nữ miền Nam");
    }

    @Test
    void partsComeFirstThenFieldsAndPositionsRunFromZero() {
        ConvertedBundle bundle = convert(EntityKind.PRODUCT, Map.of("price", "199000"),
                part(1, "product_photo", null, 0), part(2, "back", null, 1));

        assertThat(bundle.items()).extracting(BundleItem::valueType).containsExactly(
                ValueType.IMAGE, ValueType.IMAGE, ValueType.TEXT);
        assertThat(bundle.items()).extracting(BundleItem::sort).containsExactly(0, 1, 2);
        BundleItem price = bundle.items().get(2);
        assertThat(price.function()).isEqualTo("selling_text");
        assertThat(price.label()).isEqualTo("Giá");
        assertThat(price.text()).isEqualTo("199000");
    }

    @Test
    void kindGivesTheClassWithSourceUserConfirmed() {
        assertThat(V1Conversion.classOf(EntityKind.BRAND)).isEqualTo(new KindClass(SceneClass.BRAND, null));
        assertThat(V1Conversion.classOf(EntityKind.PRODUCT)).isEqualTo(new KindClass(SceneClass.OBJECT, true));
        assertThat(V1Conversion.classOf(EntityKind.CHARACTER)).isEqualTo(new KindClass(SceneClass.CHARACTER, null));
        assertThat(V1Conversion.classOf(EntityKind.VOICE)).isEqualTo(new KindClass(null, null));

        ConvertedBundle product = convert(EntityKind.PRODUCT, Map.of());
        assertThat(product.sceneClass()).isEqualTo(SceneClass.OBJECT);
        assertThat(product.isProduct()).isTrue();
        assertThat(product.sceneClassSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        ConvertedBundle voice = convert(EntityKind.VOICE, Map.of());
        assertThat(voice.sceneClass()).isNull();
        assertThat(voice.isProduct()).isNull();
        assertThat(voice.sceneClassSource()).isNull();
    }

    @Test
    void textItemIdsAreTheSameOnEveryConversionAndNameTheEntityAndTheKey() {
        Map<String, Object> fields = Map.of("voice", "Ấm áp", "do", List.of("Ngắn gọn"));

        ConvertedBundle first = convert(EntityKind.BRAND, fields);
        ConvertedBundle second = convert(EntityKind.BRAND, fields);

        assertThat(first.items()).extracting(BundleItem::id).isEqualTo(second.items().stream().map(BundleItem::id).toList());
        assertThat(first.items()).extracting(BundleItem::id).containsExactly(
                nameId(ENTITY + ":field:voice"), nameId(ENTITY + ":field:do"));
    }

    @Test
    void emptyAndBlankFieldsAreSkipped() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("do", List.of());
        fields.put("voice", "  ");
        fields.put("dont", List.of(" ", ""));
        fields.put("audience", null);
        fields.put("companyBio", 42);

        assertThat(convert(EntityKind.BRAND, fields).items()).isEmpty();
    }

    @Test
    void listsDropBlankEntriesAndEveryTextIsTrimmedAndComposed() {
        String decomposed = Normalizer.normalize("Giọng ấm", Normalizer.Form.NFD);
        Map<String, Object> fields = Map.of("voice", "  " + decomposed + "  ", "do", List.of(" a ", " ", "b"));

        List<BundleItem> items = convert(EntityKind.BRAND, fields).items();

        assertThat(items.get(0).text()).isEqualTo(Normalizer.normalize("Giọng ấm", Normalizer.Form.NFC));
        assertThat(items.get(1).text()).isEqualTo("a\nb");
    }

    @Test
    void aLongJoinedListIsNeverCut() {
        Map<String, Object> fields = Map.of("do", List.of("x".repeat(2_499), "y".repeat(2_500)));

        List<BundleItem> items = convert(EntityKind.BRAND, fields).items();

        assertThat(items).hasSize(1);
        assertThat(items.get(0).function()).isEqualTo("rules_text");
        assertThat(items.get(0).text().codePointCount(0, items.get(0).text().length())).isEqualTo(5_000);
    }

    @Test
    void aProductVersionReadsAsAHeroImageAndASellingText() {
        V1Snapshot snapshot = new V1Snapshot(EntityKind.PRODUCT, "Áo", "ao", Map.of("price", "199000"), null, List.of(),
                List.of(new Part(id(501), "product_photo", null, 0)));

        BundleSnapshot first = V1Conversion.convertSnapshot(snapshot, ENTITY, 1);
        BundleSnapshot second = V1Conversion.convertSnapshot(snapshot, ENTITY, 1);

        assertThat(first.items()).extracting(BundleItem::function).containsExactly("hero", "selling_text");
        assertThat(first.items()).extracting(BundleItem::label).containsExactly("Ảnh sản phẩm", "Giá");
        assertThat(first.items().get(1).text()).isEqualTo("199000");
        assertThat(first.items()).extracting(BundleItem::id).isEqualTo(second.items().stream().map(BundleItem::id).toList());
    }

    @Test
    void aVersionConvertsWithIdsFromTheEntityTheVersionAndThePositionOrKey() {
        V1Snapshot snapshot = new V1Snapshot(EntityKind.PRODUCT, "Áo", "ao", Map.of("price", "199000"), "Thời trang",
                List.of("Sale"), List.of(new Part(id(501), "product_photo", "Chính", 3)));

        BundleSnapshot bundle = V1Conversion.convertSnapshot(snapshot, ENTITY, 4);

        assertThat(bundle.items()).extracting(BundleItem::id).containsExactly(
                nameId(ENTITY + ":v4:part:3"), nameId(ENTITY + ":v4:field:price"));
        assertThat(bundle.items()).extracting(BundleItem::assetId).containsExactly(id(501), null);
        assertThat(bundle.items()).extracting(BundleItem::label).containsExactly("Chính", "Giá");
        assertThat(V1Conversion.convertSnapshot(snapshot, ENTITY, 5).items().get(0).id())
                .isNotEqualTo(bundle.items().get(0).id());
    }

    @Test
    void aVersionKeepsNameHandleTagsAndCategoryAndAddsNoTag() {
        V1Snapshot snapshot = new V1Snapshot(EntityKind.PRODUCT, "Áo", "ao", Map.of(), "Thời trang",
                List.of("Mùa Hè"), List.of());

        BundleSnapshot bundle = V1Conversion.convertSnapshot(snapshot, ENTITY, 1);

        assertThat(bundle.name()).isEqualTo("Áo");
        assertThat(bundle.handle()).isEqualTo("ao");
        assertThat(bundle.tags()).containsExactly("Mùa Hè");
        assertThat(bundle.categoryLabel()).isEqualTo("Thời trang");
        assertThat(bundle.sceneClass()).isEqualTo(SceneClass.OBJECT);
        assertThat(bundle.sceneClassSource()).isEqualTo(MachineSource.USER_CONFIRMED);
        assertThat(bundle.sceneClassConfidence()).isNull();
        assertThat(bundle.isProduct()).isTrue();
        assertThat(bundle.coverItemId()).isNull();
        assertThat(bundle.descriptor()).isNull();
    }

    @Test
    void aVoiceVersionHasNoClass() {
        V1Snapshot snapshot = new V1Snapshot(EntityKind.VOICE, "Giọng", "giong", Map.of("label", "Nữ"), null, List.of(),
                List.of(new Part(id(501), "voice_sample", null, 0)));

        BundleSnapshot bundle = V1Conversion.convertSnapshot(snapshot, ENTITY, 2);

        assertThat(bundle.sceneClass()).isNull();
        assertThat(bundle.sceneClassSource()).isNull();
        assertThat(bundle.isProduct()).isNull();
        assertThat(bundle.items().get(0).valueType()).isEqualTo(ValueType.AUDIO);
        assertThat(bundle.items().get(0).isVoice()).isTrue();
    }

    @Test
    void aPartWrittenWithoutAValueTypeConvertsByItsRole() {
        ConvertedBundle bundle = convert(EntityKind.VOICE, Map.of(), part(1, "voice_sample", null, 0));

        assertThat(bundle.items().get(0).valueType()).isEqualTo(ValueType.AUDIO);
        assertThat(bundle.items().get(0).isVoice()).isTrue();
        assertThat(bundle.items().get(0).label()).isEqualTo("Mẫu giọng");
    }
}

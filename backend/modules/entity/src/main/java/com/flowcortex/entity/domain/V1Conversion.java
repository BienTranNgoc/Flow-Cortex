package com.flowcortex.entity.domain;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/**
 * The one mapping from a kind-model entity to a bundle. Reading an unconverted entity, converting it on its first write
 * and the operator command all call it, so the same entity always gives the same items with the same ids. Pure: it
 * reads no state and cuts no text.
 */
public final class V1Conversion {

    /** A part of a kind-model entity as stored. The value type is derived from {@code role}, never read. */
    public record V1Part(UUID id, UUID assetId, String role, String label, int sort) {
    }

    /** The class a kind gives an entity, with its product flag. */
    public record KindClass(SceneClass sceneClass, Boolean isProduct) {
    }

    /** The items and class a conversion yields. The class, when there is one, has source {@code user_confirmed}. */
    public record ConvertedBundle(List<BundleItem> items, SceneClass sceneClass, Boolean isProduct) {

        public ConvertedBundle {
            items = List.copyOf(items);
        }

        public MachineSource sceneClassSource() {
            return sceneClass == null ? null : MachineSource.USER_CONFIRMED;
        }
    }

    private record RoleRow(String function, String label) {
    }

    private record FieldRow(String key, String function, String label) {
    }

    private static final String VOICE_SAMPLE = "voice_sample";
    private static final String VOICE_LABEL = "Giọng";

    private static final Map<String, RoleRow> ROLES = new LinkedHashMap<>();
    private static final Map<EntityKind, List<FieldRow>> FIELDS = new EnumMap<>(EntityKind.class);
    private static final Map<EntityKind, KindClass> CLASSES = new EnumMap<>(EntityKind.class);

    static {
        ROLES.put("logo", new RoleRow("logo", "Logo"));
        ROLES.put("product_photo", new RoleRow("hero", "Ảnh sản phẩm"));
        ROLES.put("detail", new RoleRow("detail", "Cận chi tiết"));
        ROLES.put("back", new RoleRow("angles", "Mặt sau"));
        ROLES.put("worn", new RoleRow("in_use", "Người mặc"));
        ROLES.put("portrait", new RoleRow("face", "Chân dung"));
        ROLES.put("style", new RoleRow("outfit", "Phong cách"));
        ROLES.put(VOICE_SAMPLE, new RoleRow("voice", "Mẫu giọng"));

        FIELDS.put(EntityKind.BRAND, List.of(
                new FieldRow("voice", "tone_text", "Giọng thương hiệu"),
                new FieldRow("companyBio", "about_text", "Mô tả công ty"),
                new FieldRow("audience", "audience_text", "Chân dung khách hàng"),
                new FieldRow("colors", "palette", null),
                new FieldRow("do", "rules_text", "Nên làm"),
                new FieldRow("dont", "rules_text", "Không được")));
        FIELDS.put(EntityKind.PRODUCT, List.of(
                new FieldRow("fullName", "name_text", null),
                new FieldRow("description", "spec_text", "Mô tả"),
                new FieldRow("price", "selling_text", "Giá"),
                new FieldRow("highlights", "selling_text", "Điểm nổi bật"),
                new FieldRow("salesUrl", "link_text", null)));
        FIELDS.put(EntityKind.CHARACTER, List.of(
                new FieldRow("description", "look_text", "Mô tả"),
                new FieldRow("voiceLabel", "persona_text", VOICE_LABEL)));
        FIELDS.put(EntityKind.VOICE, List.of(new FieldRow("label", null, VOICE_LABEL)));

        CLASSES.put(EntityKind.BRAND, new KindClass(SceneClass.BRAND, null));
        CLASSES.put(EntityKind.PRODUCT, new KindClass(SceneClass.OBJECT, true));
        CLASSES.put(EntityKind.CHARACTER, new KindClass(SceneClass.CHARACTER, null));
        CLASSES.put(EntityKind.VOICE, new KindClass(null, null));
    }

    private V1Conversion() {
    }

    /** The class and product flag a kind converts to. */
    public static KindClass classOf(EntityKind kind) {
        return CLASSES.get(kind);
    }

    /** The part roles whose function is {@code function}, in the order of the role table; empty for any other text. */
    public static List<String> rolesFor(String function) {
        return ROLES.entrySet().stream()
                .filter(entry -> entry.getValue().function().equals(function))
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * A live entity as a bundle: its parts first, keeping their ids, then its non-empty fields as text items with ids
     * derived from {@code entityId} and the field key.
     */
    public static ConvertedBundle convert(EntityKind kind, Map<String, Object> fields, List<V1Part> parts, UUID entityId) {
        return build(kind, fields, parts, key -> nameId(entityId + ":field:" + key));
    }

    /**
     * A kind-model version as a bundle snapshot. Its parts hold no id, so ids derive from {@code entityId}, the
     * {@code version} and the part's position or the field key; name, handle, tags and category stay as stored.
     */
    public static BundleSnapshot convertSnapshot(V1Snapshot snapshot, UUID entityId, int version) {
        List<V1Part> parts = snapshot.parts().stream()
                .map(part -> new V1Part(nameId(entityId + ":v" + version + ":part:" + part.sort()), part.assetId(),
                        part.role(), part.label(), part.sort()))
                .toList();
        ConvertedBundle converted = build(snapshot.kind(), snapshot.fields(), parts,
                key -> nameId(entityId + ":v" + version + ":field:" + key));
        return new BundleSnapshot(snapshot.name(), snapshot.handle(), snapshot.tags(), snapshot.categoryLabel(), null,
                converted.sceneClass(), converted.sceneClassSource(), null, converted.isProduct(), null, converted.items());
    }

    private static ConvertedBundle build(EntityKind kind, Map<String, Object> fields, List<V1Part> parts,
            Function<String, UUID> fieldId) {
        Objects.requireNonNull(kind, "kind");
        List<BundleItem> items = new ArrayList<>();
        for (V1Part part : parts.stream().sorted(Comparator.comparingInt(V1Part::sort)).toList()) {
            items.add(assetItem(part, items.size()));
        }
        for (FieldRow row : FIELDS.get(kind)) {
            String text = fieldText(row.key(), fields.get(row.key()));
            if (text != null) {
                MachineSource source = row.function() == null ? null : MachineSource.USER_CONFIRMED;
                items.add(new BundleItem(fieldId.apply(row.key()), ValueType.TEXT, items.size(), row.label(),
                        row.function(), source, null, null, null, text, true, null, null));
            }
        }
        KindClass kindClass = CLASSES.get(kind);
        return new ConvertedBundle(items, kindClass.sceneClass(), kindClass.isProduct());
    }

    private static BundleItem assetItem(V1Part part, int sort) {
        RoleRow row = ROLES.get(part.role());
        boolean audio = VOICE_SAMPLE.equals(part.role());
        String function = row == null ? null : row.function();
        String label = part.label() != null ? part.label() : row == null ? null : row.label();
        MachineSource source = function == null ? null : MachineSource.USER_CONFIRMED;
        return new BundleItem(part.id(), audio ? ValueType.AUDIO : ValueType.IMAGE, sort, label, function, source, null,
                null, part.assetId(), null, null, audio ? Boolean.TRUE : null, null);
    }

    /** A string field trimmed and composed (NFC); a list of strings joined by {@code ", "} for colours, else line breaks. */
    private static String fieldText(String key, Object value) {
        if (value instanceof String text) {
            return clean(text);
        }
        if (value instanceof Collection<?> entries) {
            List<String> lines = entries.stream()
                    .filter(String.class::isInstance)
                    .map(entry -> clean((String) entry))
                    .filter(Objects::nonNull)
                    .toList();
            return lines.isEmpty() ? null : String.join("colors".equals(key) ? ", " : "\n", lines);
        }
        return null;
    }

    private static String clean(String text) {
        String cleaned = Normalizer.normalize(text, Normalizer.Form.NFC).strip();
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static UUID nameId(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}

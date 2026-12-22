package com.flowcortex.entity.domain;

import com.flowcortex.entity.domain.BundlePatchInput.DescriptorInput;
import com.flowcortex.entity.domain.EntityRules.Checked;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Plans a bundle create or edit without touching storage: the bundle to write, or every refusal at once. A refusal
 * names a request field and a message key (and an item by index and code), never the refused value.
 */
public final class BundleRules {

    public static final int MAX_ITEMS = 60;
    public static final int TEXT_MAX = 4_000;
    public static final int DESCRIPTOR_FIELD_MAX = 120;
    public static final int DESCRIPTOR_SENTENCE_MAX = 300;
    public static final int MACHINE_CAPTION_MAX = 140;

    private static final String ITEMS = "items";
    private static final String SCENE_CLASS = "sceneClass";
    private static final String IS_PRODUCT = "isProduct";
    private static final String COVER = "coverItemId";
    private static final String DESCRIPTOR = "descriptor";
    private static final Pattern LINE_BREAK = Pattern.compile("[\\r\\n\\u0085\\u2028\\u2029]");

    /** A kind-model key of a request, which a bundle no longer accepts. */
    public enum RefusedKey {
        KIND("kind"),
        FIELDS("fields"),
        PARTS("parts");

        private final String field;

        RefusedKey(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }

        public String messageKey() {
            return "entity." + field + ".notAccepted";
        }
    }

    /** One refused item: its position in the request and why. */
    public record ItemError(int index, ItemErrorCode code) {
    }

    /**
     * A planned create. New items carry no id; {@code coverIndex} is the position of the cover item or {@code null}.
     * The class source is {@code user_confirmed} when a class is given.
     */
    public record NewPlan(SceneClass sceneClass, MachineSource sceneClassSource, Boolean isProduct,
            List<BundleItem> items, Integer coverIndex) {
    }

    /**
     * A planned edit: the bundle after it, the kept items whose function the member set, and whether the member set
     * the class (or the product flag) or wrote the descriptor.
     */
    public record PatchPlan(BundleState state, Set<UUID> functionSetIds, boolean sceneClassSet,
            boolean descriptorEdited) {
    }

    /** The refusals of a request: {@code errors} maps each field to its message key, {@code itemErrors} lists the items. */
    public static final class Violation extends RuntimeException {

        private final transient Map<String, String> errors;
        private final transient List<ItemError> itemErrors;

        Violation(Map<String, String> errors, List<ItemError> itemErrors) {
            super("Bundle refused: " + errors);
            this.errors = Collections.unmodifiableMap(new LinkedHashMap<>(errors));
            this.itemErrors = List.copyOf(itemErrors);
        }

        public Map<String, String> errors() {
            return errors;
        }

        public List<ItemError> itemErrors() {
            return itemErrors;
        }
    }

    private BundleRules() {
    }

    /** Plans a create; {@code assetKinds} maps each asset of the caller's space the request may name to its kind. */
    public static NewPlan planNew(NewBundleInput input, ItemFunctionCatalog catalog, Map<UUID, String> assetKinds) {
        Errors errors = new Errors();
        refuse(input.refusedKeys(), errors);

        Optional<SceneClass> parsed = parseClass(input.sceneClass(), errors);
        SceneClass sceneClass = parsed.orElse(null);
        Boolean isProduct = null;
        if (input.isProduct() != null && (input.sceneClass() == null || parsed.isPresent())) {
            if (sceneClass == SceneClass.OBJECT) {
                isProduct = input.isProduct();
            } else {
                errors.field(IS_PRODUCT, "entity.isProduct.notApplicable");
            }
        }

        List<BundleItem> items = planItems(input.items(), null, sceneClass, catalog, assetKinds, errors, new HashSet<>());
        Integer cover = coverIndex(input.items(), input.coverIndex(), assetKinds, errors);

        errors.throwIfAny();
        MachineSource source = sceneClass == null ? null : MachineSource.USER_CONFIRMED;
        return new NewPlan(sceneClass, source, isProduct, items, cover);
    }

    /**
     * Plans an edit over the {@code current} bundle. Absent keys keep what is stored; the items given replace the whole
     * list in order, a kept entry keeping every stored value.
     */
    public static PatchPlan planPatch(BundlePatchInput input, BundleState current, ItemFunctionCatalog catalog,
            Map<UUID, String> assetKinds, Instant now) {
        Errors errors = new Errors();
        refuse(input.refusedKeys(), errors);

        SceneClass sceneClass = current.sceneClass();
        MachineSource source = current.sceneClassSource();
        Double confidence = current.sceneClassConfidence();
        Boolean isProduct = current.isProduct();
        boolean classRefused = false;
        if (input.sceneClassSet()) {
            if (input.sceneClass() == null) {
                sceneClass = null;
                source = null;
                confidence = null;
                isProduct = null;
            } else {
                Optional<SceneClass> parsed = parseClass(input.sceneClass(), errors);
                classRefused = parsed.isEmpty();
                if (parsed.isPresent()) {
                    isProduct = parsed.get() == SceneClass.OBJECT && sceneClass == SceneClass.OBJECT ? isProduct : null;
                    sceneClass = parsed.get();
                    source = MachineSource.USER_CONFIRMED;
                    confidence = null;
                }
            }
        }
        if (input.isProductSet() && !classRefused) {
            if (input.isProduct() == null) {
                isProduct = null;
            } else if (sceneClass == SceneClass.OBJECT) {
                isProduct = input.isProduct();
            } else {
                errors.field(IS_PRODUCT, "entity.isProduct.notApplicable");
            }
        }

        Descriptor descriptor = current.descriptor();
        if (input.descriptor() != null) {
            Optional<Descriptor> edited = descriptorOf(input.descriptor(), sceneClass, current.descriptor(), now);
            if (edited.isPresent()) {
                boolean nothingToStore = current.descriptor() == null && edited.get().fields().isEmpty()
                        && edited.get().sentence().isEmpty();
                descriptor = nothingToStore ? null : edited.get();
            } else {
                errors.field(DESCRIPTOR, "entity.descriptor.invalid");
            }
        }

        Map<UUID, BundleItem> currentById = new HashMap<>();
        current.items().forEach(item -> currentById.put(item.id(), item));
        Set<UUID> functionSetIds = new LinkedHashSet<>();
        List<BundleItem> items = input.items() == null ? current.items()
                : planItems(input.items(), currentById, sceneClass, catalog, assetKinds, errors, functionSetIds);
        UUID cover = coverItemId(input, current, errors.refused(ITEMS) ? current.items() : items, errors);

        errors.throwIfAny();
        BundleState next = new BundleState(sceneClass, source, confidence, isProduct, descriptor, cover, items);
        boolean sceneClassSet = input.sceneClassSet() || input.isProductSet();
        return new PatchPlan(next, functionSetIds, sceneClassSet, !Objects.equals(descriptor, current.descriptor()));
    }

    private static void refuse(Set<RefusedKey> keys, Errors errors) {
        if (keys != null) {
            keys.forEach(key -> errors.field(key.field(), key.messageKey()));
        }
    }

    private static Optional<SceneClass> parseClass(String raw, Errors errors) {
        if (raw == null) {
            return Optional.empty();
        }
        Optional<SceneClass> parsed = SceneClass.parse(raw);
        if (parsed.isEmpty()) {
            errors.field(SCENE_CLASS, "entity.sceneClass.invalid");
        }
        return parsed;
    }

    // --- items --------------------------------------------------------------------------------------------------

    /** One entry planned: the item, or the reason it was refused. */
    private record Planned(BundleItem item, ItemErrorCode error, boolean functionSet) {

        static Planned of(BundleItem item) {
            return new Planned(item, null, false);
        }

        static Planned refused(ItemErrorCode code) {
            return new Planned(null, code, false);
        }
    }

    /**
     * The items of the request in order, positions renumbered from 0; {@code currentById} is {@code null} on a create,
     * where no entry can keep an item. Every refused entry is added to {@code errors}; the result is only meaningful
     * when none was.
     */
    private static List<BundleItem> planItems(List<ItemInput> raw, Map<UUID, BundleItem> currentById,
            SceneClass sceneClass, ItemFunctionCatalog catalog, Map<UUID, String> assetKinds, Errors errors,
            Set<UUID> functionSetIds) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_ITEMS) {
            errors.field(ITEMS, "entity.items.tooMany");
            return List.of();
        }
        Set<UUID> usedIds = new HashSet<>();
        Set<UUID> usedAssets = new HashSet<>();
        List<BundleItem> items = new ArrayList<>(raw.size());
        for (int index = 0; index < raw.size(); index++) {
            ItemInput entry = raw.get(index);
            Planned planned;
            if (entry == null) {
                planned = Planned.refused(ItemErrorCode.VALUE_MISSING);
            } else if (currentById != null && entry.id() != null) {
                planned = keptItem(entry, currentById.get(entry.id()), index, usedIds, sceneClass, catalog);
            } else {
                planned = newItem(entry, index, sceneClass, catalog, assetKinds);
            }
            if (planned.error() == null && planned.item().assetId() != null
                    && !usedAssets.add(planned.item().assetId())) {
                planned = Planned.refused(ItemErrorCode.DUPLICATE_ASSET);
            }
            if (planned.error() != null) {
                errors.item(index, planned.error());
                continue;
            }
            items.add(planned.item());
            if (planned.functionSet()) {
                functionSetIds.add(planned.item().id());
            }
        }
        return items;
    }

    private static Planned newItem(ItemInput entry, int sort, SceneClass sceneClass, ItemFunctionCatalog catalog,
            Map<UUID, String> assetKinds) {
        if (entry.assetId() == null && entry.text() == null) {
            return Planned.refused(ItemErrorCode.VALUE_MISSING);
        }
        if (entry.assetId() != null && entry.text() != null) {
            return Planned.refused(ItemErrorCode.VALUE_AMBIGUOUS);
        }
        ValueType valueType;
        UUID assetId = null;
        String text = null;
        if (entry.assetId() != null) {
            Optional<ValueType> kind = ValueType.fromAssetKind(assetKinds.get(entry.assetId()));
            if (kind.isEmpty()) {
                return Planned.refused(ItemErrorCode.ASSET_NOT_FOUND);
            }
            valueType = kind.get();
            assetId = entry.assetId();
        } else {
            String cleaned = Normalizer.normalize(entry.text(), Normalizer.Form.NFC).strip();
            if (cleaned.isEmpty()) {
                return Planned.refused(ItemErrorCode.TEXT_EMPTY);
            }
            if (codePoints(cleaned) > TEXT_MAX) {
                return Planned.refused(ItemErrorCode.TEXT_TOO_LONG);
            }
            if (refusedContent(cleaned)) {
                return Planned.refused(ItemErrorCode.TEXT_INVALID);
            }
            valueType = ValueType.TEXT;
            text = cleaned;
        }
        Checked<String> label = itemLabel(entry.label());
        if (!label.valid()) {
            return Planned.refused(ItemErrorCode.LABEL_INVALID);
        }
        Optional<ItemErrorCode> flag = flagError(entry, valueType);
        if (flag.isPresent()) {
            return Planned.refused(flag.get());
        }
        BundleItem item = new BundleItem(null, valueType, sort, label.value(), null, null, null, null, assetId, text,
                valueType == ValueType.TEXT ? !Boolean.FALSE.equals(entry.mention()) : null,
                valueType == ValueType.AUDIO ? Boolean.TRUE.equals(entry.isVoice()) : null, null);
        if (entry.function() != null) {
            Optional<ItemErrorCode> function = catalog.check(entry.function(), valueType, sceneClass);
            if (function.isPresent()) {
                return Planned.refused(function.get());
            }
            item = item.withMemberFunction(entry.function());
        }
        return Planned.of(item);
    }

    private static Planned keptItem(ItemInput entry, BundleItem stored, int sort, Set<UUID> usedIds,
            SceneClass sceneClass, ItemFunctionCatalog catalog) {
        if (stored == null) {
            return Planned.refused(ItemErrorCode.ITEM_NOT_FOUND);
        }
        if (!usedIds.add(entry.id()) || entry.assetId() != null || entry.text() != null) {
            return Planned.refused(ItemErrorCode.VALUE_AMBIGUOUS);
        }
        BundleItem item = stored.withSort(sort);
        if (entry.labelSet()) {
            Checked<String> label = itemLabel(entry.label());
            if (!label.valid()) {
                return Planned.refused(ItemErrorCode.LABEL_INVALID);
            }
            item = item.withLabel(label.value());
        }
        Optional<ItemErrorCode> flag = flagError(entry, stored.valueType());
        if (flag.isPresent()) {
            return Planned.refused(flag.get());
        }
        if (entry.mention() != null) {
            item = item.withMention(entry.mention());
        }
        if (entry.isVoice() != null) {
            item = item.withIsVoice(entry.isVoice());
        }
        boolean functionSet = false;
        if (entry.functionSet()) {
            if (entry.function() != null) {
                Optional<ItemErrorCode> function = catalog.check(entry.function(), stored.valueType(), sceneClass);
                if (function.isPresent()) {
                    return Planned.refused(function.get());
                }
            }
            BundleItem changed = item.withMemberFunction(entry.function());
            functionSet = !Objects.equals(changed.function(), stored.function())
                    || changed.functionSource() != stored.functionSource();
            item = changed;
        }
        return new Planned(item, null, functionSet);
    }

    /** A blank or absent label is none; otherwise NFC, whitespace collapsed, 1-60 code points. */
    private static Checked<String> itemLabel(String raw) {
        String cleaned = EntityText.label(raw);
        return cleaned.isEmpty() ? EntityRules.checkLabel(null) : EntityRules.checkLabel(cleaned);
    }

    /** {@code mention} applies to text only and {@code isVoice} to audio only; an absent flag is always fine. */
    private static Optional<ItemErrorCode> flagError(ItemInput entry, ValueType valueType) {
        if (entry.mention() != null && valueType != ValueType.TEXT) {
            return Optional.of(ItemErrorCode.MENTION_NOT_APPLICABLE);
        }
        if (entry.isVoice() != null && valueType != ValueType.AUDIO) {
            return Optional.of(ItemErrorCode.IS_VOICE_NOT_APPLICABLE);
        }
        return Optional.empty();
    }

    // --- cover --------------------------------------------------------------------------------------------------

    /** The requested cover position, or the first image entry; empty when no image. */
    private static Integer coverIndex(List<ItemInput> items, Integer requested, Map<UUID, String> assetKinds,
            Errors errors) {
        if (requested != null) {
            if (isImageEntry(items, requested, assetKinds)) {
                return requested;
            }
            errors.field(COVER, "entity.coverItemId.invalid");
            return null;
        }
        for (int index = 0; items != null && index < items.size(); index++) {
            if (isImageEntry(items, index, assetKinds)) {
                return index;
            }
        }
        return null;
    }

    private static boolean isImageEntry(List<ItemInput> items, int index, Map<UUID, String> assetKinds) {
        if (items == null || index < 0 || index >= items.size() || items.get(index) == null) {
            return false;
        }
        ItemInput entry = items.get(index);
        return entry.text() == null && entry.assetId() != null
                && ValueType.fromAssetKind(assetKinds.get(entry.assetId())).filter(ValueType.IMAGE::equals).isPresent();
    }

    /** The cover after an edit: the stored one while it is still an image of the list, or the one the request names. */
    private static UUID coverItemId(BundlePatchInput input, BundleState current, List<BundleItem> resulting,
            Errors errors) {
        UUID cover = isImage(resulting, current.coverItemId()) ? current.coverItemId() : null;
        if (input.coverItemSet()) {
            if (input.coverItemId() == null) {
                return null;
            }
            if (!isImage(resulting, input.coverItemId())) {
                errors.field(COVER, "entity.coverItemId.invalid");
                return cover;
            }
            return input.coverItemId();
        }
        return cover;
    }

    private static boolean isImage(List<BundleItem> items, UUID id) {
        return id != null && items.stream().anyMatch(item -> id.equals(item.id()) && item.valueType() == ValueType.IMAGE);
    }

    // --- descriptor ---------------------------------------------------------------------------------------------

    /**
     * The descriptor after a member's edit, or empty when the edit is refused. Fields are checked against the
     * resulting class; an edit that leaves an edited descriptor as it was returns that descriptor itself.
     */
    private static Optional<Descriptor> descriptorOf(DescriptorInput input, SceneClass sceneClass, Descriptor current,
            Instant now) {
        if (input.extraKeys()) {
            return Optional.empty();
        }
        String sentence = current == null ? "" : current.sentence();
        if (input.sentence() != null) {
            String cleaned = Normalizer.normalize(input.sentence(), Normalizer.Form.NFC).strip();
            if (cleaned.isEmpty() || LINE_BREAK.matcher(cleaned).find() || refusedContent(cleaned)
                    || codePoints(cleaned) > DESCRIPTOR_SENTENCE_MAX) {
                return Optional.empty();
            }
            sentence = cleaned;
        }
        Map<String, String> fields = current == null ? Map.of() : current.fields();
        if (input.fields() != null) {
            Optional<Map<String, String>> checked = descriptorFields(input.fields(), sceneClass);
            if (checked.isEmpty()) {
                return Optional.empty();
            }
            fields = checked.get();
        }
        if (current != null && current.edited() && current.fields().equals(fields) && current.sentence().equals(sentence)) {
            return Optional.of(current);
        }
        MachineSource source = current == null ? MachineSource.USER_CONFIRMED : current.source();
        return Optional.of(new Descriptor(fields, sentence, source, current == null ? null : current.model(), now, true));
    }

    private static Optional<Map<String, String>> descriptorFields(Map<String, Object> raw, SceneClass sceneClass) {
        List<String> allowed = sceneClass == null ? List.of() : Descriptor.DESCRIPTOR_FIELD_KEYS.get(sceneClass);
        Map<String, String> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            if (!allowed.contains(entry.getKey()) || !(entry.getValue() instanceof String value)) {
                return Optional.empty();
            }
            String cleaned = Normalizer.normalize(value, Normalizer.Form.NFC).strip();
            if (codePoints(cleaned) > DESCRIPTOR_FIELD_MAX || refusedContent(cleaned)
                    || (!cleaned.isEmpty() && !Descriptor.valueAllowed(entry.getKey(), cleaned))) {
                return Optional.empty();
            }
            if (!cleaned.isEmpty()) {
                fields.put(entry.getKey(), cleaned);
            }
        }
        return Optional.of(fields);
    }

    // --- shared -------------------------------------------------------------------------------------------------

    /** A signed URL or data URI, or a NUL character, which PostgreSQL text and jsonb refuse. */
    private static boolean refusedContent(String text) {
        return EntityRules.containsSignedUrlOrDataUri(text) || text.indexOf('\0') >= 0;
    }

    private static int codePoints(String text) {
        return text.codePointCount(0, text.length());
    }

    /** Collects refusals: one message key per field (the first), and every refused item. */
    private static final class Errors {

        private final Map<String, String> fields = new LinkedHashMap<>();
        private final List<ItemError> items = new ArrayList<>();

        void field(String field, String messageKey) {
            fields.putIfAbsent(field, messageKey);
        }

        void item(int index, ItemErrorCode code) {
            items.add(new ItemError(index, code));
            fields.putIfAbsent(ITEMS, code.messageKey());
        }

        boolean refused(String field) {
            return fields.containsKey(field);
        }

        void throwIfAny() {
            if (!fields.isEmpty()) {
                throw new Violation(fields, items);
            }
        }
    }
}

package com.flowcortex.entity.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** The change codes between two bundle snapshots, in the fixed order a version records them. */
public final class BundleChanges {

    public static final String CREATED = "created";
    public static final String MIGRATED = "migrated";
    public static final String RESTORED = "restored";
    public static final String ITEM_ADDED = "itemAdded";
    public static final String ITEM_REMOVED = "itemRemoved";
    public static final String ITEM_CHANGED = "itemChanged";
    public static final String TEXT_CHANGED = "textChanged";
    public static final String ITEM_RELABELED = "itemRelabeled";
    public static final String ITEMS_REORDERED = "itemsReordered";
    public static final String FUNCTION_SET = "functionSet";
    public static final String RENAMED = "renamed";
    public static final String HANDLE_CHANGED = "handleChanged";
    public static final String TAGS_CHANGED = "tagsChanged";
    public static final String COVER_CHANGED = "coverChanged";
    public static final String SCENE_CLASS_SET = "sceneClassSet";
    public static final String CATEGORY_CHANGED = "categoryChanged";
    public static final String DESCRIPTOR_EDITED = "descriptorEdited";

    /**
     * One recorded change. The item codes carry the item's {@code valueType} and {@code label} ({@code functionSet} also
     * its {@code function}), {@code sceneClassSet} the new {@code sceneClass}, {@code tagsChanged} the tag labels
     * {@code added} and {@code removed}, {@code restored} the source version {@code from}; every other part is
     * {@code null} or empty.
     */
    public record Change(String code, ValueType valueType, String label, String function, SceneClass sceneClass,
            List<String> added, List<String> removed, Integer from) {

        public Change {
            added = added == null ? List.of() : List.copyOf(added);
            removed = removed == null ? List.of() : List.copyOf(removed);
        }

        public static Change of(String code) {
            return new Change(code, null, null, null, null, List.of(), List.of(), null);
        }

        public static Change created() {
            return of(CREATED);
        }

        public static Change migrated() {
            return of(MIGRATED);
        }

        public static Change restored(int fromVersion) {
            return new Change(RESTORED, null, null, null, null, List.of(), List.of(), fromVersion);
        }

        private static Change item(String code, BundleItem item) {
            return new Change(code, item.valueType(), item.label(), null, null, List.of(), List.of(), null);
        }
    }

    /**
     * What the two snapshots cannot say: the kept items whose function the member set, and whether the member set the
     * scene class or the descriptor in this write.
     */
    public record ChangeContext(Set<UUID> functionSetIds, boolean sceneClassSet, boolean descriptorEdited) {

        public ChangeContext {
            functionSetIds = functionSetIds == null ? Set.of() : Set.copyOf(functionSetIds);
        }
    }

    private BundleChanges() {
    }

    /** What differs from {@code prev} to {@code next}; empty when nothing does. Tags compare as a set by text key. */
    public static List<Change> diff(BundleSnapshot prev, BundleSnapshot next, ChangeContext context) {
        List<Change> changes = new ArrayList<>(itemChanges(prev.items(), next.items(), context.functionSetIds()));
        if (!Objects.equals(prev.name(), next.name())) {
            changes.add(Change.of(RENAMED));
        }
        if (!Objects.equals(prev.handle(), next.handle())) {
            changes.add(Change.of(HANDLE_CHANGED));
        }
        List<String> added = labelsMissingFrom(next.tags(), prev.tags());
        List<String> removed = labelsMissingFrom(prev.tags(), next.tags());
        if (!added.isEmpty() || !removed.isEmpty()) {
            changes.add(new Change(TAGS_CHANGED, null, null, null, null, added, removed, null));
        }
        if (!Objects.equals(prev.coverItemId(), next.coverItemId())) {
            changes.add(Change.of(COVER_CHANGED));
        }
        if (context.sceneClassSet() && sceneClassDiffers(prev, next)) {
            changes.add(new Change(SCENE_CLASS_SET, null, null, null, next.sceneClass(), List.of(), List.of(), null));
        }
        if (!Objects.equals(prev.categoryLabel(), next.categoryLabel())) {
            changes.add(Change.of(CATEGORY_CHANGED));
        }
        if (context.descriptorEdited() && !Objects.equals(prev.descriptor(), next.descriptor())) {
            changes.add(Change.of(DESCRIPTOR_EDITED));
        }
        return List.copyOf(changes);
    }

    private static boolean sceneClassDiffers(BundleSnapshot prev, BundleSnapshot next) {
        return prev.sceneClass() != next.sceneClass()
                || prev.sceneClassSource() != next.sceneClassSource()
                || !Objects.equals(prev.isProduct(), next.isProduct());
    }

    /**
     * Item changes in the order a version lists them: removals in the old order, then each new item in the new order,
     * then a reorder of the items both lists hold. A removed item and an added one of the same value type and a given
     * label count as one change of that item, as the position of either can shift when other items leave in the same edit.
     */
    private static List<Change> itemChanges(List<BundleItem> prev, List<BundleItem> next, Set<UUID> functionSetIds) {
        Map<UUID, BundleItem> prevById = new HashMap<>();
        prev.forEach(item -> prevById.put(item.id(), item));
        Set<UUID> nextIds = new HashSet<>();
        next.forEach(item -> nextIds.add(item.id()));
        List<BundleItem> removed = prev.stream().filter(item -> !nextIds.contains(item.id())).toList();

        Map<UUID, BundleItem> replaced = new LinkedHashMap<>();
        Set<UUID> replacementIds = new HashSet<>();
        for (BundleItem item : next) {
            if (prevById.containsKey(item.id())) {
                continue;
            }
            removed.stream()
                    .filter(old -> !replaced.containsKey(old.id()) && sameKind(old, item))
                    .findFirst()
                    .ifPresent(twin -> {
                        replaced.put(twin.id(), item);
                        replacementIds.add(item.id());
                    });
        }

        List<Change> changes = new ArrayList<>();
        for (BundleItem old : removed) {
            if (!replaced.containsKey(old.id())) {
                changes.add(Change.item(ITEM_REMOVED, old));
            }
        }
        for (BundleItem item : next) {
            BundleItem before = prevById.get(item.id());
            if (before == null) {
                if (!replacementIds.contains(item.id())) {
                    changes.add(Change.item(ITEM_ADDED, item));
                } else {
                    changes.add(Change.item(item.valueType() == ValueType.TEXT ? TEXT_CHANGED : ITEM_CHANGED, item));
                }
                continue;
            }
            if (!Objects.equals(before.label(), item.label())) {
                changes.add(Change.item(ITEM_RELABELED, item));
            }
            if (functionSetIds.contains(item.id())) {
                changes.add(new Change(FUNCTION_SET, item.valueType(), item.label(), item.function(), null, List.of(),
                        List.of(), null));
            }
            if (!Objects.equals(before.mention(), item.mention()) || !Objects.equals(before.isVoice(), item.isVoice())) {
                changes.add(Change.item(ITEM_CHANGED, item));
            }
        }
        if (!keptOrder(prev, nextIds).equals(keptOrder(next, prevById.keySet()))) {
            changes.add(Change.of(ITEMS_REORDERED));
        }
        return changes;
    }

    /** Only a label ties a new item to a removed one; two unlabelled items of one type are a removal and an addition. */
    private static boolean sameKind(BundleItem old, BundleItem item) {
        return old.label() != null && old.valueType() == item.valueType() && old.label().equals(item.label());
    }

    /** The ids of {@code items} that {@code other} also holds, in the order of {@code items}. */
    private static List<UUID> keptOrder(List<BundleItem> items, Set<UUID> other) {
        return items.stream().map(BundleItem::id).filter(other::contains).toList();
    }

    private static List<String> labelsMissingFrom(List<String> labels, List<String> others) {
        Set<String> otherKeys = new HashSet<>();
        others.forEach(label -> otherKeys.add(EntityText.key(label)));
        Map<String, String> missing = new LinkedHashMap<>();
        for (String label : labels) {
            String key = EntityText.key(label);
            if (!otherKeys.contains(key)) {
                missing.putIfAbsent(key, label);
            }
        }
        return List.copyOf(missing.values());
    }
}

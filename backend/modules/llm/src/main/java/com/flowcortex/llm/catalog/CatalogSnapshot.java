package com.flowcortex.llm.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every capability (key, on/off) and model row the catalog held at one load, immutable. An unprimed snapshot
 * stands for "nothing loaded yet" and is told apart from a loaded catalog by {@link #primed()}.
 */
record CatalogSnapshot(Map<String, Boolean> capabilityOn, Map<String, List<ModelRow>> rowsByCapability,
        boolean primed) {

    private static final CatalogSnapshot UNPRIMED = new CatalogSnapshot(Map.of(), Map.of(), false);

    CatalogSnapshot {
        capabilityOn = Map.copyOf(capabilityOn);
        Map<String, List<ModelRow>> copy = new HashMap<>();
        rowsByCapability.forEach((capability, rows) -> copy.put(capability, List.copyOf(rows)));
        rowsByCapability = Map.copyOf(copy);
    }

    static CatalogSnapshot unprimed() {
        return UNPRIMED;
    }

    /** A primed snapshot; the rows of each capability are ordered by model key. */
    static CatalogSnapshot of(Map<String, Boolean> capabilityOn, Collection<ModelRow> rows) {
        Map<String, List<ModelRow>> grouped = new HashMap<>();
        for (ModelRow row : rows) {
            grouped.computeIfAbsent(row.capability(), key -> new ArrayList<>()).add(row);
        }
        grouped.values().forEach(group -> group.sort(Comparator.comparing(ModelRow::modelKey)));
        return new CatalogSnapshot(capabilityOn, grouped, true);
    }

    /** The rows of a capability by model key; empty when it has none. */
    List<ModelRow> rows(String capability) {
        return rowsByCapability.getOrDefault(capability, List.of());
    }
}

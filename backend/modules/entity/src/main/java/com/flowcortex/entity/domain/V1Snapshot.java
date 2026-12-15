package com.flowcortex.entity.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A kind-model version as it was stored, read only. The stored snapshot holds no kind (the kind never changes), so
 * the reader fills {@code kind} from the entity's row.
 */
public record V1Snapshot(
        EntityKind kind,
        String name,
        String handle,
        Map<String, Object> fields,
        String categoryLabel,
        List<String> tags,
        List<Part> parts) {

    /** A part as stored: the library asset, its role, an optional label and its position. */
    public record Part(UUID assetId, String role, String label, int sort) {
    }

    public V1Snapshot {
        fields = fields == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        tags = tags == null ? List.of() : List.copyOf(tags);
        parts = parts == null ? List.of() : List.copyOf(parts);
    }
}

package com.flowcortex.entity.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * What an entity looks like in words: closed per-class fields and one sentence, with who wrote them. {@code at} is
 * when the values were last written; {@code edited} is true once a member has written them.
 */
public record Descriptor(Map<String, String> fields, String sentence, MachineSource source, String model, Instant at,
        boolean edited) {

    /** The keys {@code fields} may hold for each class, in class order. */
    public static final Map<SceneClass, List<String>> DESCRIPTOR_FIELD_KEYS = Collections.unmodifiableMap(
            new EnumMap<>(Map.of(
                    SceneClass.CHARACTER,
                    List.of("subject", "gender", "ageRange", "hair", "outfit", "build", "distinctive"),
                    SceneClass.LOCATION, List.of("space", "place", "timeOfDay", "lighting", "palette"),
                    SceneClass.OBJECT, List.of("shape", "material", "color", "textOnObject", "size"),
                    SceneClass.STYLE, List.of("palette", "lighting", "grain", "lens", "era"),
                    SceneClass.BRAND, List.of("colors", "logoText", "tone"))));

    /** The keys whose value must be one of a closed set. */
    public static final Map<String, List<String>> CLOSED_VALUES = Map.of("gender", List.of("female", "male"));

    public Descriptor {
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }

    /** True when {@code key} takes any text or, being a closed key, {@code value} is one of its values. */
    public static boolean valueAllowed(String key, String value) {
        List<String> closed = CLOSED_VALUES.get(key);
        return closed == null || closed.contains(value);
    }
}

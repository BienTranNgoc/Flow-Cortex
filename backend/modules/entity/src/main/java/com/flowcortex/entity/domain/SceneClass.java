package com.flowcortex.entity.domain;

import java.util.Locale;
import java.util.Optional;

/** The part an entity plays in a scene. The declaration order is the order classes are listed in. */
public enum SceneClass {
    CHARACTER,
    LOCATION,
    OBJECT,
    STYLE,
    BRAND;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The class whose lower-case wire value is exactly {@code value}. */
    public static Optional<SceneClass> parse(String value) {
        for (SceneClass sceneClass : values()) {
            if (sceneClass.wire().equals(value)) {
                return Optional.of(sceneClass);
            }
        }
        return Optional.empty();
    }
}

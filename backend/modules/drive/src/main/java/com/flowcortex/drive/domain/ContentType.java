package com.flowcortex.drive.domain;

import java.util.Locale;
import java.util.Optional;

/** What a Memory entry holds; the lowercase name is its wire and database value. */
public enum ContentType {
    TEXT, IMAGE, VIDEO, AUDIO;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<ContentType> fromWire(String value) {
        for (ContentType type : values()) {
            if (type.wire().equals(value)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}

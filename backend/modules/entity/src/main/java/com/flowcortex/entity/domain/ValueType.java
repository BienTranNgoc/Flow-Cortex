package com.flowcortex.entity.domain;

import java.util.Locale;
import java.util.Optional;

/** What an item holds: an asset of the library (image, video, audio) or a text. */
public enum ValueType {
    IMAGE,
    VIDEO,
    AUDIO,
    TEXT;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean isAsset() {
        return this != TEXT;
    }

    /** The value type whose lower-case wire value is exactly {@code value}. */
    public static Optional<ValueType> parse(String value) {
        for (ValueType type : values()) {
            if (type.wire().equals(value)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }

    /** The value type of an asset of this library kind; empty for a kind an item cannot hold. */
    public static Optional<ValueType> fromAssetKind(String assetKind) {
        return parse(assetKind).filter(ValueType::isAsset);
    }
}

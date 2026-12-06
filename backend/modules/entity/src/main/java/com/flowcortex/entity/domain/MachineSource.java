package com.flowcortex.entity.domain;

import java.util.Locale;
import java.util.Optional;

/** Who stated a machine-layer value (a scene class, an item function, a descriptor). */
public enum MachineSource {
    AI_INFERRED,
    USER_CONFIRMED,
    STUDIO;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The source whose lower-case wire value is exactly {@code value}. */
    public static Optional<MachineSource> parse(String value) {
        for (MachineSource source : values()) {
            if (source.wire().equals(value)) {
                return Optional.of(source);
            }
        }
        return Optional.empty();
    }
}

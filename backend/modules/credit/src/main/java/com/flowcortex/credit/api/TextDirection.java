package com.flowcortex.credit.api;

import java.util.Optional;

/** Which side of a text call a price covers. */
public enum TextDirection {
    IN("in", PricingUnit.PER_1M_TOKENS_IN),
    OUT("out", PricingUnit.PER_1M_TOKENS_OUT);

    private final String wire;
    private final PricingUnit unit;

    TextDirection(String wire, PricingUnit unit) {
        this.wire = wire;
        this.unit = unit;
    }

    public String wire() {
        return wire;
    }

    public PricingUnit unit() {
        return unit;
    }

    public static Optional<TextDirection> fromWire(String wire) {
        for (TextDirection direction : values()) {
            if (direction.wire.equals(wire)) {
                return Optional.of(direction);
            }
        }
        return Optional.empty();
    }
}

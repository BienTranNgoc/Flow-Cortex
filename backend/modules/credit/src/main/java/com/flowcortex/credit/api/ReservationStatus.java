package com.flowcortex.credit.api;

import java.util.Locale;

/**
 * Lifecycle state of a credit reservation.
 */
public enum ReservationStatus {
    RESERVED("reserved"),
    SETTLED("settled"),
    RELEASED("released");

    private final String wire;

    ReservationStatus(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public static ReservationStatus fromWire(String wire) {
        if (wire == null) {
            throw new IllegalArgumentException("status wire value must not be null");
        }
        return switch (wire.toLowerCase(Locale.ROOT)) {
            case "reserved" -> RESERVED;
            case "settled" -> SETTLED;
            case "released" -> RELEASED;
            default -> throw new IllegalArgumentException("Unknown reservation status: " + wire);
        };
    }
}

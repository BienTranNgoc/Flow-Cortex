package com.flowcortex.credit.api;

import java.math.BigDecimal;
import java.util.Map;

/**
 * One price row active now, markup included. {@code modelKey} and {@code dimensions} are null when the key has
 * none. {@code charged} marks the one row a run of the capability is charged by today.
 */
public record PriceRow(
        PricingUnit unit,
        String providerKey,
        String modelKey,
        Map<String, Object> dimensions,
        BigDecimal creditsPerUnit,
        boolean charged) {

    public PriceRow {
        dimensions = dimensions == null ? null : Map.copyOf(dimensions);
    }
}

package com.flowcortex.credit.api;

import java.util.List;

/**
 * What a capability costs. {@code estimatorKind} is {@code rate_card}, {@code free}, {@code mc} (sampled, not
 * yet priceable) or {@code none} (no mapping). {@code rows} are empty unless the kind is {@code rate_card}.
 * {@code creditsPerRun} is the whole credits a run is charged at the unit's default quantity: {@code 0} for
 * {@code free}, null when no fixed price exists.
 */
public record PriceTable(String estimatorKind, List<PriceRow> rows, Long creditsPerRun) {

    public PriceTable {
        rows = List.copyOf(rows);
    }
}

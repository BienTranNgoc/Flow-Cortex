package com.flowcortex.credit.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One text price row: credits per million tokens and the row's markup, in force from {@code effectiveFrom}. */
public record TextPrice(UUID id, BigDecimal creditsPerMillion, BigDecimal markupPct, Instant effectiveFrom) {
}

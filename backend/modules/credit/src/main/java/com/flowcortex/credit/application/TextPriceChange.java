package com.flowcortex.credit.application;

import com.flowcortex.credit.domain.RateCard;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Decides what a price change of one text key does to its rows. The rows given are every row of the key whose
 * window has not ended at {@code now}; overlapping windows are refused because two rows active at one instant
 * make every price read of the key throw.
 */
final class TextPriceChange {

    sealed interface Decision permits Conflict, Unchanged, Replace, Insert {
    }

    /** The key's rows already cover a window that the change would overlap. */
    record Conflict() implements Decision {
    }

    /** The open row already carries this price and markup. */
    record Unchanged(RateCard open) implements Decision {
    }

    /** End the open row at {@code at} and insert the new row from the same instant. */
    record Replace(UUID openId, Instant at) implements Decision {
    }

    /** No live row: insert the first row from {@code at}. */
    record Insert(Instant at) implements Decision {
    }

    private TextPriceChange() {
    }

    static Decision decide(List<RateCard> live, Instant now, BigDecimal price, BigDecimal markup) {
        List<RateCard> open = live.stream().filter(row -> row.effectiveTo() == null).toList();
        boolean otherLiveRow = live.size() > open.size() || open.size() > 1;
        if (otherLiveRow) {
            return new Conflict();
        }
        if (open.isEmpty()) {
            return new Insert(now);
        }
        RateCard current = open.get(0);
        if (!current.effectiveFrom().isBefore(now)) {
            return new Conflict();
        }
        if (current.creditsPerUnit().compareTo(price) == 0 && current.markupPct().compareTo(markup) == 0) {
            return new Unchanged(current);
        }
        return new Replace(current.id(), now);
    }
}

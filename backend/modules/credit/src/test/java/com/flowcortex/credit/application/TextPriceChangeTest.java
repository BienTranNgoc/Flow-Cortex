package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.application.TextPriceChange.Conflict;
import com.flowcortex.credit.application.TextPriceChange.Decision;
import com.flowcortex.credit.application.TextPriceChange.Insert;
import com.flowcortex.credit.application.TextPriceChange.Replace;
import com.flowcortex.credit.application.TextPriceChange.Unchanged;
import com.flowcortex.credit.domain.RateCard;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TextPriceChangeTest {

    private static final Instant NOW = Instant.parse("2026-11-27T09:00:00Z");

    private static RateCard row(String price, String markup, String from, String to) {
        return new RateCard(UUID.randomUUID(), "text", PricingUnit.PER_1M_TOKENS_IN, "gemini", "gemini-3.8-flash", null,
                new BigDecimal(price), new BigDecimal(markup), Instant.parse(from), to == null ? null : Instant.parse(to));
    }

    private static Decision decide(List<RateCard> live, String price, String markup) {
        return TextPriceChange.decide(live, NOW, new BigDecimal(price), new BigDecimal(markup));
    }

    @Test
    void aClosedRowEndingAfterNowWithNoOpenRowIsAConflict() {
        RateCard closed = row("2", "0", "2026-11-01T00:00:00Z", "2026-12-10T00:00:00Z");

        assertThat(decide(List.of(closed), "3", "0")).isInstanceOf(Conflict.class);
    }

    @Test
    void aClosedFutureRowBesideTheOpenRowIsAConflict() {
        RateCard open = row("2", "0", "2026-10-01T00:00:00Z", null);
        RateCard future = row("5", "0", "2026-12-01T00:00:00Z", "2026-12-05T00:00:00Z");

        assertThat(decide(List.of(open, future), "3", "0")).isInstanceOf(Conflict.class);
        assertThat(decide(List.of(open, future), "2", "0")).isInstanceOf(Conflict.class);
    }

    @Test
    void anOpenRowStartingAfterNowIsAConflict() {
        RateCard open = row("2", "0", "2026-12-01T00:00:00Z", null);

        assertThat(decide(List.of(open), "3", "0")).isInstanceOf(Conflict.class);
    }

    @Test
    void anOpenRowStartingExactlyNowIsAConflict() {
        RateCard open = row("2", "0", "2026-11-27T09:00:00Z", null);

        assertThat(decide(List.of(open), "3", "0")).isInstanceOf(Conflict.class);
    }

    @Test
    void theSamePriceAndMarkupLeavesTheOpenRowUntouchedComparedAsNumbers() {
        RateCard open = row("2", "0", "2026-10-01T00:00:00Z", null);

        assertThat(decide(List.of(open), "2.000000", "0.00")).isEqualTo(new Unchanged(open));
    }

    @Test
    void aDifferentPriceOrMarkupReplacesTheOpenRowFromNow() {
        RateCard open = row("2", "0", "2026-10-01T00:00:00Z", null);

        assertThat(decide(List.of(open), "3", "10")).isEqualTo(new Replace(open.id(), NOW));
        assertThat(decide(List.of(open), "2", "10")).isEqualTo(new Replace(open.id(), NOW));
        assertThat(decide(List.of(open), "3", "0")).isEqualTo(new Replace(open.id(), NOW));
    }

    @Test
    void noLiveRowInsertsFromNow() {
        assertThat(decide(List.of(), "3", "10")).isEqualTo(new Insert(NOW));
    }
}

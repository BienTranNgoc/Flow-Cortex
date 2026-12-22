package com.flowcortex.credit.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.credit.api.PricingUnit;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreditDomainTest {

    private static final Instant T1 = Instant.parse("2026-10-18T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-10-19T00:00:00Z");

    private static RateCard card(String ref, PricingUnit unit, String provider, String model,
            Map<String, Object> dims, Instant from, Instant to) {
        return new RateCard(UUID.randomUUID(), ref, unit, provider, model, dims,
                BigDecimal.TEN, BigDecimal.ZERO, from, to);
    }

    @Test
    void rateCardActiveWindowAndDimensions() {
        RateCard bounded = card("r", PricingUnit.PER_IMAGE, "p", null, Map.of("res", 720), T1, T2);
        RateCard open = card("r", PricingUnit.PER_IMAGE, "p", null, Map.of(), T1, null);
        RateCard nullDims = card("r", PricingUnit.PER_IMAGE, "p", null, null, T1, null);

        assertThat(bounded.activeAt(T1.minusSeconds(1))).isFalse();
        assertThat(bounded.activeAt(T1)).isTrue();
        assertThat(bounded.activeAt(T2)).isFalse();
        assertThat(open.activeAt(T2.plusSeconds(100))).isTrue();

        assertThat(bounded.hasDimensions()).isTrue();
        assertThat(open.hasDimensions()).isFalse();
        assertThat(nullDims.hasDimensions()).isFalse();
    }

    @Test
    void rateCardSameKeyComparesAllFieldsAndNestedDimensions() {
        RateCard base = card("r", PricingUnit.PER_IMAGE, "p", "m",
                Map.of("n", 720, "nested", Map.of("k", "v"), "list", List.of(1, 2)), T1, null);
        RateCard sameNumericScale = card("r", PricingUnit.PER_IMAGE, "p", "m",
                Map.of("n", 720.0, "nested", Map.of("k", "v"), "list", List.of(1.0, 2)), T1, null);

        assertThat(base.sameKey(sameNumericScale)).isTrue();
        assertThat(base.sameKey(card("other", PricingUnit.PER_IMAGE, "p", "m", null, T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_REQUEST, "p", "m", null, T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "q", "m", null, T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "p", "m2", null, T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "p", "m", Map.of("n", 720), T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "p", "m",
                Map.of("n", 720, "nested", Map.of("k", "x"), "list", List.of(1, 2)), T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "p", "m",
                Map.of("n", 720, "nested", Map.of("k", "v"), "list", List.of(1)), T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "p", "m",
                Map.of("n", 720, "nested", Map.of("k", "v"), "list", List.of(1, 3)), T1, null))).isFalse();
        assertThat(base.sameKey(card("r", PricingUnit.PER_IMAGE, "p", "m",
                Map.of("other", 720, "nested", Map.of("k", "v"), "list", List.of(1, 2)), T1, null))).isFalse();
        assertThat(RateCard.dimensionsEqual(null, Map.of())).isTrue();
    }

    @Test
    void capabilityPricingKindAndJpaEntityGetters() {
        CapabilityPricing cp = new CapabilityPricing("c", CapabilityPricing.Kind.MC, null, null, null, null);
        assertThat(cp.quantityParams()).isEmpty();
        assertThat(CapabilityPricing.Kind.FREE.wire()).isEqualTo("free");
        assertThat(CapabilityPricing.Kind.fromWire("rate_card")).contains(CapabilityPricing.Kind.RATE_CARD);
        assertThat(CapabilityPricing.Kind.fromWire("unknown")).isEmpty();

        CreditLedgerEntry entry = new CreditLedgerEntry();
        assertThat(entry.getId()).isNull();
        assertThat(entry.getUserId()).isNull();
        assertThat(entry.getRunId()).isNull();
        assertThat(entry.getRunStepId()).isNull();
        assertThat(entry.getAttempt()).isZero();
        assertThat(entry.getKind()).isNull();
        assertThat(entry.getAmount()).isZero();
        assertThat(entry.getCreatedAt()).isNull();

        CreditWallet wallet = new CreditWallet();
        assertThat(wallet.getUserId()).isNull();
        assertThat(wallet.getBalance()).isZero();
    }
}

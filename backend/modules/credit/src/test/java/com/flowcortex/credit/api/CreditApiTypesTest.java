package com.flowcortex.credit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class CreditApiTypesTest {

    @Test
    void reservationStatusWireRoundTripAndValidation() {
        assertThat(ReservationStatus.RESERVED.wire()).isEqualTo("reserved");
        assertThat(ReservationStatus.fromWire("RESERVED")).isEqualTo(ReservationStatus.RESERVED);
        assertThat(ReservationStatus.fromWire("settled")).isEqualTo(ReservationStatus.SETTLED);
        assertThat(ReservationStatus.fromWire("released")).isEqualTo(ReservationStatus.RELEASED);
        assertThatThrownBy(() -> ReservationStatus.fromWire(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReservationStatus.fromWire("unknown")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void textDirectionWireUnitAndLookup() {
        assertThat(TextDirection.IN.wire()).isEqualTo("in");
        assertThat(TextDirection.IN.unit()).isEqualTo(PricingUnit.PER_1M_TOKENS_IN);
        assertThat(TextDirection.OUT.wire()).isEqualTo("out");
        assertThat(TextDirection.OUT.unit()).isEqualTo(PricingUnit.PER_1M_TOKENS_OUT);
        assertThat(TextDirection.fromWire("in")).contains(TextDirection.IN);
        assertThat(TextDirection.fromWire("out")).contains(TextDirection.OUT);
        assertThat(TextDirection.fromWire("other")).isEmpty();
    }

    @Test
    void rateLineValidatesRequiredFieldsAndCopiesDimensions() {
        assertThatThrownBy(() -> new RateLine(null, PricingUnit.PER_IMAGE, "p", null, null, RateQuantity.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLine(" ", PricingUnit.PER_IMAGE, "p", null, null, RateQuantity.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLine("r", PricingUnit.PER_IMAGE, null, null, null, RateQuantity.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLine("r", PricingUnit.PER_IMAGE, " ", null, null, RateQuantity.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLine("r", null, "p", null, null, RateQuantity.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLine("r", PricingUnit.PER_IMAGE, "p", null, null, null))
                .isInstanceOf(IllegalArgumentException.class);

        RateLine withDims = new RateLine("r", PricingUnit.PER_IMAGE, "p", "m", Map.of("k", "v"), RateQuantity.DEFAULT);
        assertThat(withDims.dimensions()).containsEntry("k", "v");
    }
}

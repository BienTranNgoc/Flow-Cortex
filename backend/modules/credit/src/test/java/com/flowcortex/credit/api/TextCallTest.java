package com.flowcortex.credit.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class TextCallTest {

    private static final TextModel MODEL = new TextModel("gemini", "gemini-3.8-flash");

    @Test
    void aCallWithBothDirectionsIsTwoLinesOnTheTextKey() {
        List<RateLine> lines = TextCall.lines(MODEL, 1_500_000, 250_000);

        assertThat(lines).hasSize(2);
        RateLine in = lines.get(0);
        assertThat(in.rateCardRef()).isEqualTo("text");
        assertThat(in.pricingUnit()).isEqualTo(PricingUnit.PER_1M_TOKENS_IN);
        assertThat(in.providerKey()).isEqualTo("gemini");
        assertThat(in.modelKey()).isEqualTo("gemini-3.8-flash");
        assertThat(in.dimensions()).isNull();
        assertThat(in.quantity().tokensIn()).isEqualTo(1_500_000L);
        RateLine out = lines.get(1);
        assertThat(out.rateCardRef()).isEqualTo("text");
        assertThat(out.pricingUnit()).isEqualTo(PricingUnit.PER_1M_TOKENS_OUT);
        assertThat(out.providerKey()).isEqualTo("gemini");
        assertThat(out.modelKey()).isEqualTo("gemini-3.8-flash");
        assertThat(out.dimensions()).isNull();
        assertThat(out.quantity().tokensOut()).isEqualTo(250_000L);
    }

    @Test
    void aCallWithOutputOnlyIsOneOutputLine() {
        List<RateLine> lines = TextCall.lines(MODEL, 0, 500_000);

        assertThat(lines).singleElement().satisfies(line -> {
            assertThat(line.pricingUnit()).isEqualTo(PricingUnit.PER_1M_TOKENS_OUT);
            assertThat(line.quantity().tokensOut()).isEqualTo(500_000L);
        });
    }

    @Test
    void aCallWithNoTokensHasNoLines() {
        assertThat(TextCall.lines(MODEL, 0, 0)).isEmpty();
    }

    @Test
    void negativeTokenCountsAreRefused() {
        assertThatThrownBy(() -> TextCall.lines(MODEL, -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TextCall.lines(MODEL, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBlankProviderOrModelIsRefused() {
        assertThatThrownBy(() -> new TextModel(" ", "gemini-3.8-flash")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TextModel("gemini", "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TextModel(null, "gemini-3.8-flash")).isInstanceOf(IllegalArgumentException.class);
    }
}

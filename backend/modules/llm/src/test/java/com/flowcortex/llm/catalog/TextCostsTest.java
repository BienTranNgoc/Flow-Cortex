package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPrices;
import com.flowcortex.llm.descriptor.SeededModelDescriptors;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TextCostsTest {

    private static final TextModel FLASH = new TextModel("gemini", "gemini-3.8-flash");

    private final TextPrices prices = mock(TextPrices.class);
    private final TextCosts costs = new TextCosts(new SeededModelDescriptors(), prices);

    private static TextPrice price(String credits, String markup) {
        return new TextPrice(UUID.randomUUID(), new BigDecimal(credits), new BigDecimal(markup), Instant.EPOCH);
    }

    @Test
    void tokensArePricedPerMillionWithMarkupAndNotRoundedUp() {
        when(prices.pricesOf(List.of(FLASH))).thenReturn(
                List.of(new TextModelPrices(FLASH, price("2000", "10"), price("8000", "0"))));

        assertThat(costs.credits(FLASH.modelKey(), 100, 20)).contains(new BigDecimal("0.380000"));
    }

    @Test
    void aMissingPriceMattersOnlyForADirectionThatHasTokens() {
        when(prices.pricesOf(List.of(FLASH))).thenReturn(
                List.of(new TextModelPrices(FLASH, price("2000", "0"), null)));

        assertThat(costs.credits(FLASH.modelKey(), 100, 20)).isEmpty();
        assertThat(costs.credits(FLASH.modelKey(), 100, 0)).contains(new BigDecimal("0.200000"));
    }

    @Test
    void anUndescribedModelHasNoCost() {
        assertThat(costs.credits("gemini-3.5-flash", 100, 20)).isEmpty();
    }
}

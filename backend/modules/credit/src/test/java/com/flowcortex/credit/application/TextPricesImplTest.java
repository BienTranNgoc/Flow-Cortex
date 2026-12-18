package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextDirection;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPriceConflictException;
import com.flowcortex.credit.domain.RateCard;
import com.flowcortex.credit.infrastructure.RateBookRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

class TextPricesImplTest {

    private static final Instant NOW = Instant.parse("2026-10-18T09:00:00Z");
    private static final Instant PAST = NOW.minusSeconds(3600);
    private static final TextModel FLASH = new TextModel("gemini", "flash");
    private static final TextModel PRO = new TextModel("gemini", "pro");

    private final RateBookRepository rates = mock(RateBookRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final TextPricesImpl service = new TextPricesImpl(rates, clock);

    private static RateCard card(TextModel model, PricingUnit unit, BigDecimal price, BigDecimal markup, Instant from) {
        return new RateCard(UUID.randomUUID(), TextCall.REF, unit, model.providerKey(), model.modelKey(),
                null, price, markup, from, null);
    }

    @Test
    void emptyModelListReturnsEmptyWithoutQuerying() {
        assertThat(service.pricesOf(List.of())).isEmpty();
        verifyNoInteractions(rates);
    }

    @Test
    void pricesOfMatchesProviderModelAndDirection() {
        RateCard flashIn = card(FLASH, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.TEN, BigDecimal.ZERO, PAST);
        RateCard flashOut = card(FLASH, PricingUnit.PER_1M_TOKENS_OUT, BigDecimal.valueOf(30), BigDecimal.ZERO, PAST);
        RateCard otherProvider = new RateCard(UUID.randomUUID(), TextCall.REF, PricingUnit.PER_1M_TOKENS_IN,
                "openai", "flash", null, BigDecimal.ONE, BigDecimal.ZERO, PAST, null);
        when(rates.findTextCards(List.of(FLASH, PRO))).thenReturn(List.of(flashIn, flashOut, otherProvider));

        List<TextModelPrices> result = service.pricesOf(List.of(FLASH, PRO));

        assertThat(result).hasSize(2);
        assertThat(result.get(0).in().id()).isEqualTo(flashIn.id());
        assertThat(result.get(0).out().id()).isEqualTo(flashOut.id());
        assertThat(result.get(1).in()).isNull();
        assertThat(result.get(1).out()).isNull();
    }

    @Test
    void changeInsertsFirstPriceAndHandlesDuplicateKey() {
        when(rates.lockLiveTextRows(FLASH, PricingUnit.PER_1M_TOKENS_IN, NOW)).thenReturn(List.of());
        RateCard inserted = card(FLASH, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.TEN, BigDecimal.ONE, NOW);
        when(rates.insertTextRow(FLASH, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.TEN, BigDecimal.ONE, NOW))
                .thenReturn(inserted)
                .thenThrow(new DuplicateKeyException("dup"));

        TextPrice created = service.change(FLASH, TextDirection.IN, BigDecimal.TEN, BigDecimal.ONE);
        assertThat(created.id()).isEqualTo(inserted.id());

        assertThatThrownBy(() -> service.change(FLASH, TextDirection.IN, BigDecimal.TEN, BigDecimal.ONE))
                .isInstanceOf(TextPriceConflictException.class);
    }

    @Test
    void changeReturnsExistingWhenUnchanged() {
        RateCard open = card(FLASH, PricingUnit.PER_1M_TOKENS_OUT, BigDecimal.TEN, BigDecimal.ZERO, PAST);
        when(rates.lockLiveTextRows(FLASH, PricingUnit.PER_1M_TOKENS_OUT, NOW)).thenReturn(List.of(open));

        TextPrice result = service.change(FLASH, TextDirection.OUT, BigDecimal.TEN, BigDecimal.ZERO);

        assertThat(result.id()).isEqualTo(open.id());
        verify(rates, never()).closeRow(any(), any());
        verify(rates, never()).insertTextRow(any(), any(), any(), any(), any());
    }

    @Test
    void changeReplacesOpenRowAndThrowsOnLostRaceOrOverlap() {
        RateCard open = card(FLASH, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.TEN, BigDecimal.ZERO, PAST);
        RateCard replaced = card(FLASH, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.valueOf(20), BigDecimal.ZERO, NOW);
        when(rates.lockLiveTextRows(FLASH, PricingUnit.PER_1M_TOKENS_IN, NOW)).thenReturn(List.of(open));
        when(rates.closeRow(open.id(), NOW)).thenReturn(1).thenReturn(0);
        when(rates.insertTextRow(FLASH, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.valueOf(20), BigDecimal.ZERO, NOW))
                .thenReturn(replaced);

        TextPrice result = service.change(FLASH, TextDirection.IN, BigDecimal.valueOf(20), BigDecimal.ZERO);
        assertThat(result.id()).isEqualTo(replaced.id());

        assertThatThrownBy(() -> service.change(FLASH, TextDirection.IN, BigDecimal.valueOf(20), BigDecimal.ZERO))
                .isInstanceOf(TextPriceConflictException.class);

        when(rates.lockLiveTextRows(FLASH, PricingUnit.PER_1M_TOKENS_IN, NOW)).thenReturn(List.of(open, replaced));
        assertThatThrownBy(() -> service.change(FLASH, TextDirection.IN, BigDecimal.valueOf(30), BigDecimal.ZERO))
                .isInstanceOf(TextPriceConflictException.class);
        verify(rates, never()).closeRow(eq(replaced.id()), any());
    }
}

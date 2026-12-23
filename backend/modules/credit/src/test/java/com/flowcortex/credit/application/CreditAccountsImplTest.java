package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.PriceRow;
import com.flowcortex.credit.api.PriceTable;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.credit.api.RateQuantity;
import com.flowcortex.credit.domain.CapabilityPricing;
import com.flowcortex.credit.domain.CapabilityPricing.Kind;
import com.flowcortex.credit.domain.CreditLedgerEntry;
import com.flowcortex.credit.domain.CreditWallet;
import com.flowcortex.credit.domain.RateCard;
import com.flowcortex.credit.infrastructure.CreditLedgerRepository.RunCharge;
import com.flowcortex.credit.infrastructure.CreditLedgerRepository;
import com.flowcortex.credit.infrastructure.CreditWalletRepository;
import com.flowcortex.credit.infrastructure.RateBookRepository;
import com.flowcortex.credit.infrastructure.RateBookRepository.PricingRows;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CreditAccountsImplTest {

    private static final Instant NOW = Instant.parse("2026-10-18T09:00:00Z");
    private static final short ATTEMPT = 2;
    private static final Instant SINCE = Instant.parse("2026-10-18T00:00:00Z");

    private final RateBookRepository rates = mock(RateBookRepository.class);
    private final CreditWalletRepository wallets = mock(CreditWalletRepository.class);
    private final CreditLedgerRepository ledger = mock(CreditLedgerRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final UUID userId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final UUID stepId = UUID.randomUUID();

    @BeforeEach
    void seededRates() {
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        Map<String, List<RateCard>> cards = new HashMap<>();
        seed(mappings, cards, "probe", 10);
        seed(mappings, cards, "extract_audio", 20);
        mappings.put("echo", new CapabilityPricing("echo", Kind.FREE, null, null, null, List.of()));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));
    }

    private CreditAccountsImpl accounts(boolean enabled) {
        return new CreditAccountsImpl(new CreditProperties(enabled, 10_000), rates, wallets, ledger, clock);
    }

    private static void seed(Map<String, CapabilityPricing> mappings, Map<String, List<RateCard>> cards, String ref,
            int credits) {
        mappings.put(ref, new CapabilityPricing(ref, Kind.RATE_CARD, ref, PricingUnit.PER_REQUEST, "flowcortex",
                List.of()));
        cards.put(ref, List.of(card(ref, PricingUnit.PER_REQUEST, "flowcortex", credits, SINCE)));
    }

    private static RateCard card(String ref, PricingUnit unit, String provider, double credits, Instant from) {
        return new RateCard(UUID.randomUUID(), ref, unit, provider, null, null, BigDecimal.valueOf(credits),
                BigDecimal.ZERO, from, null);
    }

    private void givenMapping(CapabilityPricing mapping, List<RateCard> cardsOfRef) {
        Map<String, List<RateCard>> cards = mapping.ref() == null ? Map.of() : Map.of(mapping.ref(), cardsOfRef);
        when(rates.findPricing(anyCollection()))
                .thenReturn(new PricingRows(Map.of(mapping.capability(), mapping), cards));
    }

    @Test
    void reportsTheSwitchAndPricesStepTypesThroughTheMapping() {
        CreditAccountsImpl accounts = accounts(true);

        assertThat(accounts.enabled()).isTrue();
        assertThat(accounts(false).enabled()).isFalse();
        assertThat(accounts.estimate(List.of("probe", "extract_audio"))).isEqualTo(30);
        assertThat(accounts.estimate(List.of("probe", "echo"))).isEqualTo(10);
        assertThatThrownBy(() -> accounts.estimate(List.of("probe", "render_video")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("render_video");
    }

    @Test
    void anEmptyTypeListCostsNothingWithoutReadingTheRates() {
        assertThat(accounts(true).estimate(List.of())).isZero();

        verify(rates, never()).findPricing(any());
    }

    @Test
    void stepPricesReadsTheDistinctTypesOnceAndPricesEachAsTheEstimateDoes() {
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        Map<String, List<RateCard>> cards = new HashMap<>();
        seed(mappings, cards, "probe", 10);
        seed(mappings, cards, "echo", 1);
        mappings.put("APPROVAL_CHECKPOINT",
                new CapabilityPricing("APPROVAL_CHECKPOINT", Kind.FREE, null, null, null, List.of()));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));
        CreditAccountsImpl accounts = accounts(true);

        Map<String, Long> prices = accounts.stepPrices(List.of("probe", "probe", "APPROVAL_CHECKPOINT", "echo"));

        assertThat(prices).containsOnly(Map.entry("probe", 10L), Map.entry("APPROVAL_CHECKPOINT", 0L),
                Map.entry("echo", 1L));
        verify(rates, times(1)).findPricing(anyCollection());
        verify(rates).findPricing(Set.of("probe", "APPROVAL_CHECKPOINT", "echo"));
        assertThat(prices.get("probe")).isEqualTo(accounts.estimate(List.of("probe")));
        assertThatThrownBy(() -> accounts.stepPrices(List.of("probe", "render_video")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("render_video");
    }

    @Test
    void stepPricesOfNoTypesIsEmptyWithoutReadingTheRates() {
        assertThat(accounts(true).stepPrices(List.of())).isEmpty();

        verify(rates, never()).findPricing(any());
    }

    @Test
    void anUnmappedTypeIsNamedWithItsReasonAndTheTablesAtStartup() {
        CreditAccountsImpl accounts = accounts(true);

        accounts.requirePriced(List.of("probe", "echo"));
        assertThatThrownBy(() -> accounts.requirePriced(List.of("probe", "render_video")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("render_video (no mapping)")
                .hasMessageContaining("capability_pricing");
    }

    @Test
    void aTypeMappedToSampledPricingCannotBePriced() {
        givenMapping(new CapabilityPricing("sampled", Kind.MC, null, null, null, List.of()), List.of());

        assertThatThrownBy(() -> accounts(true).estimate(List.of("sampled")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sampled");
    }

    @Test
    void aTypeWhoseOnlyCardStartsInTheFutureCannotBePriced() {
        givenMapping(new CapabilityPricing("later", Kind.RATE_CARD, "later", PricingUnit.PER_REQUEST, "flowcortex",
                List.of()), List.of(card("later", PricingUnit.PER_REQUEST, "flowcortex", 10, NOW.plusSeconds(60))));

        assertThatThrownBy(() -> accounts(true).estimate(List.of("later")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("later");
    }

    @Test
    void aRefWithOneKeyIsPricedByItsQuantityAndAnAmbiguousOrUnknownRefThrowsNamingIt() {
        RateCard perImage = card("image.gen", PricingUnit.PER_IMAGE, "gemini", 6, SINCE);
        RateCard videoA = card("video.gen", PricingUnit.PER_SECOND_VIDEO, "veo", 1, SINCE);
        RateCard videoB = card("video.gen", PricingUnit.PER_SECOND_VIDEO, "kling", 2, SINCE);
        when(rates.findCards(anyCollection())).thenAnswer(call -> Map.of(
                "image.gen", List.of(perImage), "video.gen", List.of(videoA, videoB)));
        CreditAccountsImpl accounts = accounts(true);

        assertThat(accounts.estimate("image.gen", RateQuantity.DEFAULT)).isEqualTo(6);
        assertThat(accounts.estimate("image.gen",
                new RateQuantity(null, 3L, null, null, null, null, null, null, null))).isEqualTo(18);
        assertThatThrownBy(() -> accounts.estimate("video.gen", RateQuantity.DEFAULT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("video.gen")
                .hasMessageContaining("ambiguous");
        assertThatThrownBy(() -> accounts.estimate("nothing", RateQuantity.DEFAULT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nothing");
    }

    @Test
    void linesAreSummedAndAnUnpricedLineThrowsNamingItsRef() {
        RateCard perRequest = card("text", PricingUnit.PER_REQUEST, "gemini", 4, SINCE);
        RateCard perSecond = card("audio", PricingUnit.PER_SECOND_VIDEO, "worker", 1, SINCE);
        when(rates.findCards(anyCollection())).thenReturn(Map.of(
                "text", List.of(perRequest), "audio", List.of(perSecond)));
        CreditAccountsImpl accounts = accounts(true);
        RateLine request = new RateLine("text", PricingUnit.PER_REQUEST, "gemini", null, null, RateQuantity.DEFAULT);
        RateLine seconds = new RateLine("audio", PricingUnit.PER_SECOND_VIDEO, "worker", null, null,
                new RateQuantity(null, null, null, null, BigDecimal.TEN, null, null, null, null));
        RateLine unpriced = new RateLine("video.gen", PricingUnit.PER_SECOND_VIDEO, "veo", null, null,
                RateQuantity.DEFAULT);

        assertThat(accounts.estimateLines(List.of(request, seconds))).isEqualTo(14);
        assertThat(accounts.estimateLines(List.of())).isZero();
        assertThatThrownBy(() -> accounts.estimateLines(List.of(request, unpriced)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("video.gen");
    }

    @Test
    void aStepIsChargedOnlyWhenTheLedgerAcceptsTheDebit() {
        when(ledger.debit(any(), eq(userId), eq(runId), eq(stepId), eq(ATTEMPT), eq(10L), eq(NOW))).thenReturn(1);

        assertThat(accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "probe")).isTrue();
    }

    @Test
    void aStepTheBalanceCannotCoverIsRefusedWithoutWriting() {
        when(ledger.debit(any(), eq(userId), eq(runId), eq(stepId), eq(ATTEMPT), eq(20L), eq(NOW))).thenReturn(0);

        assertThat(accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "extract_audio")).isFalse();
    }

    @Test
    void aFreeStepAndADisabledSwitchAllowTheStepWithoutALedgerRow() {
        assertThat(accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "echo")).isTrue();
        assertThat(accounts(false).debitForStep(userId, runId, stepId, ATTEMPT, "probe")).isTrue();

        verify(ledger, never()).debit(any(), any(), any(), any(), anyShort(), anyLong(), any());
    }

    @Test
    void aStepWithNoPriceIsNeitherChargedNorAllowed() {
        assertThatThrownBy(() -> accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "render_video"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("render_video");

        verify(ledger, never()).debit(any(), any(), any(), any(), anyShort(), anyLong(), any());
    }

    @Test
    void aStepWithLinesIsChargedWhatTheLinesCostInOneLedgerDebitKeyedByStepAndAttempt() {
        RateCard perImage = new RateCard(UUID.randomUUID(), "image.gen", PricingUnit.PER_IMAGE, "fal", "nano-banana",
                null, BigDecimal.valueOf(15), BigDecimal.ZERO, SINCE, null);
        when(rates.findCards(anyCollection())).thenReturn(Map.of("image.gen", List.of(perImage)));
        when(ledger.debit(any(), eq(userId), eq(runId), eq(stepId), eq(ATTEMPT), eq(45L), eq(NOW))).thenReturn(1);
        RateLine threeImages = new RateLine("image.gen", PricingUnit.PER_IMAGE, "fal", "nano-banana", null,
                new RateQuantity(null, 3L, null, null, null, null, null, null, null));

        assertThat(accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "image.gen", List.of(threeImages)))
                .isTrue();

        verify(ledger).debit(any(), eq(userId), eq(runId), eq(stepId), eq(ATTEMPT), eq(45L), eq(NOW));
        verify(rates, never()).findPricing(anyCollection());
    }

    @Test
    void aStepWithLinesTheBalanceCannotCoverIsRefusedAndAZeroPriceWritesNothing() {
        RateCard perImage = new RateCard(UUID.randomUUID(), "image.gen", PricingUnit.PER_IMAGE, "fal", "nano-banana",
                null, BigDecimal.valueOf(15), BigDecimal.ZERO, SINCE, null);
        when(rates.findCards(anyCollection())).thenReturn(Map.of("image.gen", List.of(perImage)));
        when(ledger.debit(any(), eq(userId), eq(runId), eq(stepId), eq(ATTEMPT), eq(15L), eq(NOW))).thenReturn(0);
        RateLine oneImage = new RateLine("image.gen", PricingUnit.PER_IMAGE, "fal", "nano-banana", null,
                RateQuantity.DEFAULT);

        assertThat(accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "image.gen", List.of(oneImage)))
                .isFalse();
        assertThat(accounts(true).debitForStep(userId, runId, stepId, ATTEMPT, "image.gen", List.of())).isTrue();

        verify(ledger, times(1)).debit(any(), any(), any(), any(), anyShort(), anyLong(), any());
    }

    @Test
    void aStepWithLinesWritesNothingAndReadsNoRateWhenCreditsAreOff() {
        RateLine line = new RateLine("image.gen", PricingUnit.PER_IMAGE, "fal", "nano-banana", null,
                RateQuantity.DEFAULT);

        assertThat(accounts(false).debitForStep(userId, runId, stepId, ATTEMPT, "image.gen", List.of(line))).isTrue();

        verify(ledger, never()).debit(any(), any(), any(), any(), anyShort(), anyLong(), any());
        verify(rates, never()).findCards(anyCollection());
    }

    @Test
    void aChargeMadeFromLinesIsRefundedForTheAmountTheLedgerRecorded() {
        givenDebit(45L);
        when(ledger.refund(any(), eq(stepId), eq(ATTEMPT), eq(NOW))).thenReturn(1);

        accounts(true).refundStep(runId, stepId, ATTEMPT, "provider_unavailable");

        verify(ledger).refund(any(), eq(stepId), eq(ATTEMPT), eq(NOW));
    }

    @Test
    void aSystemFailureAsksTheLedgerToRefundTheStepsDebitAndTheLedgerKeepsItToOnce() {
        givenDebit(20L);
        when(ledger.refund(any(), eq(stepId), eq(ATTEMPT), eq(NOW))).thenReturn(1).thenReturn(0);

        accounts(true).refundStep(runId, stepId, ATTEMPT, "lease_expired");
        accounts(true).refundStep(runId, stepId, ATTEMPT, "lease_expired");

        verify(ledger, times(2)).refund(any(), eq(stepId), eq(ATTEMPT), eq(NOW));
    }

    @Test
    void aFailureTheMemberCausedIsNotRefunded() {
        givenDebit(20L);

        accounts(true).refundStep(runId, stepId, ATTEMPT, "INSUFFICIENT_CREDITS");

        verify(ledger, never()).refund(any(), any(), anyShort(), any());
    }

    @Test
    void aStepThatWasNeverChargedAndADisabledSwitchRefundNothing() {
        when(ledger.findByRunStepIdAndAttemptAndKind(stepId, ATTEMPT, CreditLedgerEntry.DEBIT))
                .thenReturn(Optional.empty());

        accounts(true).refundStep(runId, stepId, ATTEMPT, "run_timeout");
        accounts(false).refundStep(runId, stepId, ATTEMPT, "run_timeout");

        verify(ledger, never()).refund(any(), any(), anyShort(), any());
    }

    @Test
    void priceTablesListTheRowsActiveNowWithMarkup() {
        Instant longAgo = NOW.minusSeconds(86_400L * 20);
        Instant ended = NOW.minusSeconds(86_400L * 10);
        Instant future = NOW.plusSeconds(86_400L);
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        mappings.put("a", perRequest("a", "a"));
        mappings.put("b", perRequest("b", "b"));
        Map<String, List<RateCard>> cards = new HashMap<>();
        cards.put("a", List.of(
                row("a", PricingUnit.PER_REQUEST, "flowcortex", null, null, BigDecimal.valueOf(9), 0, longAgo, ended),
                row("a", PricingUnit.PER_REQUEST, "flowcortex", null, null, BigDecimal.valueOf(0.4), 25, ended, future),
                row("a", PricingUnit.PER_REQUEST, "flowcortex", null, null, BigDecimal.valueOf(7), 0, future, null)));
        cards.put("b", List.of(row("b", PricingUnit.PER_REQUEST, "flowcortex", null, null,
                BigDecimal.ONE.divide(BigDecimal.valueOf(3), 18, java.math.RoundingMode.HALF_UP), 0, ended, null)));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));

        Map<String, PriceTable> tables = accounts(true).priceTables(List.of("a", "b"));

        assertThat(tables.get("a").rows()).hasSize(1);
        assertThat(tables.get("a").rows().get(0).creditsPerUnit()).isEqualTo(new BigDecimal("0.5"));
        assertThat(tables.get("b").rows().get(0).creditsPerUnit()).isEqualTo(new BigDecimal("0.333333333333"));
    }

    @Test
    void priceTablesNameTheKindOfFreeSampledAndUnmappedCapabilities() {
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        mappings.put("APPROVAL_CHECKPOINT",
                new CapabilityPricing("APPROVAL_CHECKPOINT", Kind.FREE, null, null, null, List.of()));
        mappings.put("sampled", new CapabilityPricing("sampled", Kind.MC, null, null, null, List.of()));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, Map.of()));

        Map<String, PriceTable> tables = accounts(true).priceTables(List.of("APPROVAL_CHECKPOINT", "sampled", "ghost"));

        assertThat(tables.get("APPROVAL_CHECKPOINT")).isEqualTo(new PriceTable("free", List.of(), 0L));
        assertThat(tables.get("sampled")).isEqualTo(new PriceTable("mc", List.of(), null));
        assertThat(tables.get("ghost")).isEqualTo(new PriceTable("none", List.of(), null));
    }

    @Test
    void priceTablesMarkTheChargedRowAndTheRunPrice() {
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        mappings.put("a", perRequest("a", "a"));
        mappings.put("onlyModel", perRequest("onlyModel", "onlyModel"));
        Map<String, List<RateCard>> cards = new HashMap<>();
        cards.put("a", List.of(
                row("a", PricingUnit.PER_REQUEST, "flowcortex", null, null, BigDecimal.valueOf(0.4), 25, SINCE, null),
                row("a", PricingUnit.PER_REQUEST, "flowcortex", "m1", null, BigDecimal.valueOf(0.4), 25, SINCE, null)));
        cards.put("onlyModel", List.of(
                row("onlyModel", PricingUnit.PER_REQUEST, "flowcortex", "m1", null, BigDecimal.TEN, 0, SINCE, null)));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));

        Map<String, PriceTable> tables = accounts(true).priceTables(List.of("a", "onlyModel"));

        assertThat(tables.get("a").rows()).extracting(PriceRow::modelKey, PriceRow::charged)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(null, true),
                        org.assertj.core.groups.Tuple.tuple("m1", false));
        assertThat(tables.get("a").creditsPerRun()).isEqualTo(1L);
        assertThat(tables.get("onlyModel").rows()).extracting(PriceRow::charged).containsExactly(false);
        assertThat(tables.get("onlyModel").creditsPerRun()).isNull();
    }

    @Test
    void priceTablesListEveryDimensionVariant() {
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        mappings.put("vid", new CapabilityPricing("vid", Kind.RATE_CARD, "vid", PricingUnit.PER_SECOND_VIDEO, "p",
                List.of()));
        Map<String, List<RateCard>> cards = new HashMap<>();
        cards.put("vid", List.of(
                row("vid", PricingUnit.PER_SECOND_VIDEO, "q", "m", Map.of("resolution", "720p"), BigDecimal.ONE, 0,
                        SINCE, null),
                row("vid", PricingUnit.PER_SECOND_VIDEO, "p", "m", Map.of("resolution", "720p"), BigDecimal.ONE, 0,
                        SINCE, null),
                row("vid", PricingUnit.PER_SECOND_VIDEO, "p", "m", Map.of("resolution", "1080p"), BigDecimal.TWO, 0,
                        SINCE, null)));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));

        PriceTable table = accounts(true).priceTables(List.of("vid")).get("vid");

        assertThat(table.rows()).extracting(PriceRow::providerKey, r -> r.dimensions().get("resolution"))
                .containsExactly(org.assertj.core.groups.Tuple.tuple("p", "1080p"),
                        org.assertj.core.groups.Tuple.tuple("p", "720p"),
                        org.assertj.core.groups.Tuple.tuple("q", "720p"));
        assertThat(table.rows()).noneMatch(PriceRow::charged);
        assertThat(table.creditsPerRun()).isNull();
    }

    @Test
    void priceTablesListPerModelTextRows() {
        Map<String, CapabilityPricing> mappings = new HashMap<>();
        mappings.put("text", new CapabilityPricing("text", Kind.RATE_CARD, "text", PricingUnit.PER_1M_TOKENS_IN,
                "gemini", List.of()));
        Map<String, List<RateCard>> cards = new HashMap<>();
        cards.put("text", List.of(
                row("text", PricingUnit.PER_1M_TOKENS_OUT, "gemini", "flash", null, BigDecimal.TEN, 0, SINCE, null),
                row("text", PricingUnit.PER_1M_TOKENS_IN, "gemini", "flash", null, BigDecimal.ONE, 0, SINCE, null)));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));

        PriceTable table = accounts(true).priceTables(List.of("text")).get("text");

        assertThat(table.rows()).extracting(PriceRow::unit, PriceRow::modelKey)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(PricingUnit.PER_1M_TOKENS_IN, "flash"),
                        org.assertj.core.groups.Tuple.tuple(PricingUnit.PER_1M_TOKENS_OUT, "flash"));
        assertThat(table.rows()).noneMatch(PriceRow::charged);
    }

    @Test
    void priceTablesReadOnceForManyCapabilities() {
        accounts(true).priceTables(List.of("probe", "extract_audio", "echo", "probe"));

        verify(rates, times(1)).findPricing(anyCollection());
        assertThat(accounts(true).priceTables(List.of())).isEmpty();
        verify(rates, times(1)).findPricing(anyCollection());
    }

    private static CapabilityPricing perRequest(String capability, String ref) {
        return new CapabilityPricing(capability, Kind.RATE_CARD, ref, PricingUnit.PER_REQUEST, "flowcortex",
                List.of());
    }

    private static RateCard row(String ref, PricingUnit unit, String provider, String model,
            Map<String, Object> dimensions, BigDecimal credits, int markupPct, Instant from, Instant to) {
        return new RateCard(UUID.randomUUID(), ref, unit, provider, model, dimensions, credits,
                BigDecimal.valueOf(markupPct), from, to);
    }

    private void givenDebit(long amount) {
        CreditLedgerEntry debit = mock(CreditLedgerEntry.class);
        when(debit.getUserId()).thenReturn(userId);
        when(debit.getAmount()).thenReturn(amount);
        when(ledger.findByRunStepIdAndAttemptAndKind(stepId, ATTEMPT, CreditLedgerEntry.DEBIT))
                .thenReturn(Optional.of(debit));
    }

    @Test
    void balanceGrantedAndChargedForRunQueriesDelegateToRepositories() {
        CreditWallet wallet = mock(CreditWallet.class);
        when(wallet.getBalance()).thenReturn(250L);
        when(wallets.findById(userId)).thenReturn(Optional.of(wallet)).thenReturn(Optional.empty());
        when(ledger.sumByUserIdAndKindIn(userId, CreditLedgerEntry.CREDITING_KINDS)).thenReturn(1000L);
        when(ledger.sumChargedForRun(runId)).thenReturn(45L);

        UUID run2 = UUID.randomUUID();
        RunCharge c1 = mock(RunCharge.class);
        when(c1.getRunId()).thenReturn(runId);
        when(c1.getCharged()).thenReturn(45L);
        RunCharge c2 = mock(RunCharge.class);
        when(c2.getRunId()).thenReturn(run2);
        when(c2.getCharged()).thenReturn(15L);
        when(ledger.sumChargedForRuns(List.of(runId, run2))).thenReturn(List.of(c1, c2));
        when(ledger.sumChargedForRunsOf(userId, SINCE)).thenReturn(List.of(c1));

        CreditAccountsImpl svc = accounts(true);
        assertThat(svc.balance(userId)).isEqualTo(250L);
        assertThat(svc.balance(userId)).isZero();
        assertThat(svc.granted(userId)).isEqualTo(1000L);
        assertThat(svc.chargedForRun(runId)).isEqualTo(45L);
        assertThat(svc.chargedForRuns(List.of())).isEmpty();
        assertThat(svc.chargedForRuns(List.of(runId, run2))).containsEntry(runId, 45L).containsEntry(run2, 15L);
        assertThat(svc.chargedForRunsOf(userId, SINCE)).containsOnly(Map.entry(runId, 45L));
    }

    @Test
    void chargedForRunStepsMapsTheGroupedRowsByStep() {
        UUID step1 = UUID.randomUUID();
        UUID step2 = UUID.randomUUID();
        CreditLedgerRepository.StepCharge s1 = mock(CreditLedgerRepository.StepCharge.class);
        when(s1.getRunStepId()).thenReturn(step1);
        when(s1.getCharged()).thenReturn(25L);
        CreditLedgerRepository.StepCharge s2 = mock(CreditLedgerRepository.StepCharge.class);
        when(s2.getRunStepId()).thenReturn(step2);
        when(s2.getCharged()).thenReturn(10L);
        when(ledger.sumChargedForRunSteps(runId)).thenReturn(List.of(s1, s2));

        assertThat(accounts(true).chargedForRunSteps(runId)).containsOnly(Map.entry(step1, 25L),
                Map.entry(step2, 10L));
    }

    @Test
    void requirePricedEmptyAndEstimateAndPriceTableEdgeCases() {
        CreditAccountsImpl svc = accounts(true);
        svc.requirePriced(List.of());

        RateCard withModel = row("ref", PricingUnit.PER_IMAGE, "p", "m", null, BigDecimal.TEN, 0, SINCE, null);
        RateCard withDims = row("ref", PricingUnit.PER_IMAGE, "p", null, Map.of("k", "v"), BigDecimal.TEN, 0, SINCE,
                null);
        RateCard futureCard = row("ref", PricingUnit.PER_IMAGE, "p", null, null, BigDecimal.TEN, 0,
                NOW.plusSeconds(60), null);
        when(rates.findCards(anyCollection())).thenReturn(Map.of("ref", List.of(withModel, withDims, futureCard)));

        assertThatThrownBy(() -> svc.estimate("ref", RateQuantity.DEFAULT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ref");

        RateLine detailedLine = new RateLine("ref", PricingUnit.PER_IMAGE, "p", "m2", Map.of("k", "v"),
                RateQuantity.DEFAULT);
        assertThatThrownBy(() -> svc.estimateLines(List.of(detailedLine)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("m2")
                .hasMessageContaining("k=v");

        Map<String, CapabilityPricing> mappings = Map.of("dup", perRequest("dup", "dup"));
        Map<String, List<RateCard>> cards = Map.of("dup", List.of(
                row("dup", PricingUnit.PER_REQUEST, "flowcortex", null, null, BigDecimal.ONE, 0, SINCE, null),
                row("dup", PricingUnit.PER_REQUEST, "flowcortex", null, null, BigDecimal.TWO, 0, SINCE, null)));
        when(rates.findPricing(anyCollection())).thenReturn(new PricingRows(mappings, cards));

        PriceTable table = svc.priceTables(List.of("dup")).get("dup");
        assertThat(table.rows()).hasSize(2);
        assertThat(table.rows()).noneMatch(PriceRow::charged);
        assertThat(table.creditsPerRun()).isNull();
    }
}

package com.flowcortex.app.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.app.llm.OllamaTextSeed;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextDirection;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPriceConflictException;
import com.flowcortex.credit.api.TextPrices;
import com.flowcortex.credit.infrastructure.RateBookRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Text prices on the rate card, read and changed through the credit port, with credits on. Rows are dated
 * relative to the test's start instant and only this test's own model keys are cleaned before and after
 * each test, because the Postgres container is shared across IT classes.
 */
@Testcontainers
@SpringBootTest(properties = "flowcortex.credits.enabled=true")
class TextPricesIT extends AbstractPostgresBootTest {

    private static final TextModel FLASH = new TextModel("gemini", "text-prices-it-flash");
    private static final TextModel LITE = new TextModel("gemini", "text-prices-it-lite");

    @Autowired
    private TextPrices textPrices;

    @Autowired
    private CreditAccounts creditAccounts;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private RateBookRepository rates;

    private Instant t0;

    @BeforeEach
    void startInstant() {
        removeWhatTheTestAdded();
        t0 = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @AfterEach
    void removeWhatTheTestAdded() {
        jdbc.update("DELETE FROM rate_card WHERE rate_card_ref = 'text' AND model_key IN (?, ?)",
                FLASH.modelKey(), LITE.modelKey());
    }

    private void insertRow(TextModel model, TextDirection direction, String price, String markup, Instant from,
            Instant to) {
        jdbc.update("INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key,"
                + " credits_per_unit, markup_pct, effective_from, effective_to) VALUES (?, 'text', ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), direction.unit().wire(), model.providerKey(), model.modelKey(),
                new BigDecimal(price), new BigDecimal(markup), Timestamp.from(from),
                to == null ? null : Timestamp.from(to));
    }

    private Instant ago(int days) {
        return t0.minus(Duration.ofDays(days));
    }

    private Instant ahead(int days) {
        return t0.plus(Duration.ofDays(days));
    }

    private List<Map<String, Object>> rowsOf(TextModel model, TextDirection direction) {
        return jdbc.queryForList("SELECT id, credits_per_unit, markup_pct, effective_from, effective_to"
                + " FROM rate_card WHERE rate_card_ref = 'text' AND pricing_unit = ? AND model_key = ?"
                + " ORDER BY effective_from", direction.unit().wire(), model.modelKey());
    }

    private long openRows(TextModel model, TextDirection direction) {
        return rowsOf(model, direction).stream().filter(row -> row.get("effective_to") == null).count();
    }

    private TextModelPrices pricesOf(TextModel model) {
        return textPrices.pricesOf(List.of(model)).get(0);
    }

    @Test
    void twoDirectionsOfOneModelReadBack() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(26), null);
        insertRow(FLASH, TextDirection.OUT, "8", "0", ago(26), null);

        TextModelPrices prices = pricesOf(FLASH);

        assertThat(prices.in().creditsPerMillion()).isEqualByComparingTo("2");
        assertThat(prices.out().creditsPerMillion()).isEqualByComparingTo("8");
    }

    @Test
    void oneModelDoesNotPriceAnother() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(26), null);
        insertRow(FLASH, TextDirection.OUT, "8", "0", ago(26), null);

        TextModelPrices prices = pricesOf(LITE);

        assertThat(prices.model()).isEqualTo(LITE);
        assertThat(prices.in()).isNull();
        assertThat(prices.out()).isNull();
    }

    @Test
    void theRowActiveNowPricesAfterADatedChange() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(20), ago(7));
        insertRow(FLASH, TextDirection.IN, "3", "0", ago(7), null);

        TextPrice in = pricesOf(FLASH).in();

        assertThat(in.creditsPerMillion()).isEqualByComparingTo("3");
        assertThat(in.effectiveFrom()).isEqualTo(ago(7));
    }

    @Test
    void aPriceNotYetInEffectIsAbsent() {
        insertRow(FLASH, TextDirection.OUT, "8", "0", ahead(3), null);

        assertThat(pricesOf(FLASH).out()).isNull();
    }

    @Test
    void severalModelsAreReadInInputOrderByOneStatement() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(26), null);
        insertRow(LITE, TextDirection.IN, "1", "0", ago(26), null);
        clearInvocations(rates);

        List<TextModelPrices> prices = textPrices.pricesOf(List.of(FLASH, LITE));

        assertThat(prices).extracting(TextModelPrices::model).containsExactly(FLASH, LITE);
        assertThat(prices.get(0).in().creditsPerMillion()).isEqualByComparingTo("2");
        assertThat(prices.get(1).in().creditsPerMillion()).isEqualByComparingTo("1");
        verify(rates, times(1)).findTextCards(anyList());
    }

    @Test
    void noModelsAnswerEmptyWithoutAStatement() {
        clearInvocations(rates);

        assertThat(textPrices.pricesOf(List.of())).isEmpty();

        verify(rates, never()).findTextCards(anyList());
    }

    @Test
    void aCallIsPricedByBothDirections() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(26), null);
        insertRow(FLASH, TextDirection.OUT, "8", "0", ago(26), null);

        assertThat(creditAccounts.estimateLines(TextCall.lines(FLASH, 1_500_000, 250_000))).isEqualTo(5);
        assertThat(creditAccounts.estimateLines(TextCall.lines(FLASH, 0, 500_000))).isEqualTo(4);
    }

    @Test
    void anUnpricedDirectionFailsNamingTheRefAndTheModel() {
        insertRow(LITE, TextDirection.IN, "1", "0", ago(26), null);

        assertThatThrownBy(() -> creditAccounts.estimateLines(TextCall.lines(LITE, 1_000, 1_000)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("text")
                .hasMessageContaining(LITE.modelKey());
    }

    @Test
    void theShippedOllamaModelIsFreeAndAnotherOllamaTagIsUnpriced() {
        OllamaTextSeed.reseed(jdbc);
        TextModel shipped = new TextModel("ollama", OllamaTextSeed.MODEL_KEY);

        assertThat(creditAccounts.estimateLines(TextCall.lines(shipped, 1_000_000, 1_000_000))).isZero();
        Map<String, Object> row = jdbc.queryForMap("SELECT provider_key, mode, enabled, not_implemented, tier"
                + " FROM model_catalog WHERE capability = 'llm.text' AND model_key = ?", OllamaTextSeed.MODEL_KEY);
        assertThat(row).containsEntry("provider_key", "ollama").containsEntry("mode", "text")
                .containsEntry("enabled", false).containsEntry("not_implemented", false).containsEntry("tier", null);
        assertThatThrownBy(() -> creditAccounts
                .estimateLines(TextCall.lines(new TextModel("ollama", "ollama/not-shipped:1b"), 1_000, 1_000)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ollama/not-shipped:1b");
    }

    @Test
    void theDefaultOllamaModelIsFreeAndShipsEnabledAtTheStandardTier() {
        OllamaTextSeed.reseed(jdbc);
        TextModel shipped = new TextModel("ollama", OllamaTextSeed.DEFAULT_MODEL_KEY);

        assertThat(creditAccounts.estimateLines(TextCall.lines(shipped, 1_000_000, 1_000_000))).isZero();
        Map<String, Object> row = jdbc.queryForMap("SELECT provider_key, mode, enabled, not_implemented, tier"
                + " FROM model_catalog WHERE capability = 'llm.text' AND model_key = ?",
                OllamaTextSeed.DEFAULT_MODEL_KEY);
        assertThat(row).containsEntry("provider_key", "ollama").containsEntry("mode", "text")
                .containsEntry("enabled", true).containsEntry("not_implemented", false)
                .containsEntry("tier", "standard");
    }

    @Test
    void aFirstPriceOpensARowFromNow() {
        TextPrice price = textPrices.change(FLASH, TextDirection.IN, new BigDecimal("2"), BigDecimal.ZERO);

        assertThat(price.creditsPerMillion()).isEqualByComparingTo("2");
        assertThat(price.effectiveFrom()).isAfterOrEqualTo(t0);
        List<Map<String, Object>> rows = rowsOf(FLASH, TextDirection.IN);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("effective_to")).isNull();
        assertThat(pricesOf(FLASH).in().id()).isEqualTo(price.id());
    }

    @Test
    void aNewPriceEndsTheOpenRowAndKeepsHistory() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(7), null);

        TextPrice price = textPrices.change(FLASH, TextDirection.IN, new BigDecimal("3"), new BigDecimal("10"));

        List<Map<String, Object>> rows = rowsOf(FLASH, TextDirection.IN);
        assertThat(rows).hasSize(2);
        Instant endedAt = ((Timestamp) rows.get(0).get("effective_to")).toInstant();
        assertThat(endedAt).isEqualTo(price.effectiveFrom());
        assertThat(rows.get(1).get("effective_to")).isNull();
        assertThat((BigDecimal) rows.get(1).get("markup_pct")).isEqualByComparingTo("10");
        assertThat(creditAccounts.estimateLines(TextCall.lines(FLASH, 1_000_000, 0))).isEqualTo(4);
    }

    @Test
    void theSamePriceWritesNoRow() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(7), null);
        TextPrice before = pricesOf(FLASH).in();

        TextPrice price = textPrices.change(FLASH, TextDirection.IN, new BigDecimal("2.000000"),
                new BigDecimal("0.00"));

        assertThat(price.id()).isEqualTo(before.id());
        assertThat(rowsOf(FLASH, TextDirection.IN)).hasSize(1);
        assertThat(openRows(FLASH, TextDirection.IN)).isEqualTo(1);
    }

    @Test
    void anOpenRowDatedAfterNowRefusesTheChange() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ahead(3), null);
        List<Map<String, Object>> before = rowsOf(FLASH, TextDirection.IN);

        assertThatThrownBy(() -> textPrices.change(FLASH, TextDirection.IN, new BigDecimal("3"), BigDecimal.ZERO))
                .isInstanceOf(TextPriceConflictException.class);

        assertThat(rowsOf(FLASH, TextDirection.IN)).isEqualTo(before);
    }

    @Test
    void aRowEndingAfterNowWithNoOpenRowRefusesTheChange() {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(5), ahead(5));
        List<Map<String, Object>> before = rowsOf(FLASH, TextDirection.IN);

        assertThatThrownBy(() -> textPrices.change(FLASH, TextDirection.IN, new BigDecimal("3"), BigDecimal.ZERO))
                .isInstanceOf(TextPriceConflictException.class);

        assertThat(rowsOf(FLASH, TextDirection.IN)).isEqualTo(before);
    }

    @Test
    void twoAdminsChangingOneKeyAtOnceLeaveOneOpenRow() throws Exception {
        insertRow(FLASH, TextDirection.IN, "2", "0", ago(7), null);

        List<Object> outcomes = changeAtOnce(FLASH, TextDirection.IN, "3", "4");

        assertThat(openRows(FLASH, TextDirection.IN)).isEqualTo(1);
        assertOneWonAndLosersConflicted(outcomes);
    }

    @Test
    void twoFirstPricesAtOnceLeaveOneOpenRow() throws Exception {
        List<Object> outcomes = changeAtOnce(FLASH, TextDirection.OUT, "5", "6");

        assertThat(openRows(FLASH, TextDirection.OUT)).isEqualTo(1);
        assertOneWonAndLosersConflicted(outcomes);
    }

    private static void assertOneWonAndLosersConflicted(List<Object> outcomes) {
        assertThat(outcomes).anyMatch(outcome -> outcome instanceof TextPrice);
        assertThat(outcomes).allMatch(outcome -> outcome instanceof TextPrice
                || outcome instanceof TextPriceConflictException);
    }

    private List<Object> changeAtOnce(TextModel model, TextDirection direction, String first, String second)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (String price : List.of(first, second)) {
                Callable<Object> change = () -> {
                    ready.countDown();
                    go.await();
                    try {
                        return textPrices.change(model, direction, new BigDecimal(price), BigDecimal.ZERO);
                    } catch (TextPriceConflictException lost) {
                        return lost;
                    }
                };
                futures.add(pool.submit(change));
            }
            ready.await();
            go.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                try {
                    outcomes.add(future.get());
                } catch (ExecutionException failed) {
                    throw new AssertionError("a concurrent change failed with something other than a conflict",
                            failed.getCause());
                }
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }
}

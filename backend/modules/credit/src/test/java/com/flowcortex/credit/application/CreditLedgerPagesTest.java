package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.application.CreditLedgerPages.InvalidQueryException;
import com.flowcortex.credit.application.CreditLedgerPages.Query;
import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.credit.infrastructure.CreditLedgerReader;
import com.flowcortex.user.api.ActivityCursor;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreditLedgerPagesTest {

    private static final Instant T = Instant.parse("2026-12-23T10:00:00.123456Z");

    private final CreditLedgerReader reader = mock(CreditLedgerReader.class);
    private final CreditLedgerPages pages = new CreditLedgerPages(reader);
    private final UUID userId = UUID.randomUUID();

    private static LedgerLine line() {
        return new LedgerLine(UUID.randomUUID(), LedgerEntryType.CHARGE, -10, null, T, null, null);
    }

    @Test
    void aFurtherRowBecomesTheCursorOfTheNextPageAndIsNotShown() {
        LedgerLine first = line();
        LedgerLine second = line();
        when(reader.page(userId, null, null, null, null, 2)).thenReturn(List.of(first, second));

        CreditLedgerPages.Page page = pages.page(userId, new Query(null, null, null, null, 1));

        assertThat(page.lines()).containsExactly(first);
        ActivityCursor cursor = ActivityCursor.decode(page.nextCursor());
        assertThat(cursor).isEqualTo(new ActivityCursor(T, "credit_ledger", first.id()));

        when(reader.page(userId, null, null, null, cursor, 2)).thenReturn(List.of(second));
        CreditLedgerPages.Page last = pages.page(userId, new Query(null, null, null, page.nextCursor(), 1));
        assertThat(last.lines()).containsExactly(second);
        assertThat(last.nextCursor()).isNull();
    }

    @Test
    void aMalformedCursorAndAPeriodThatEndsBeforeItStartsNameTheirParameter() {
        assertThatThrownBy(() -> pages.page(userId, new Query(null, null, null, "nope", 1)))
                .isInstanceOf(InvalidQueryException.class)
                .extracting(e -> ((InvalidQueryException) e).parameter()).isEqualTo("cursor");
        assertThatThrownBy(() -> pages.page(userId, new Query(null, T, T, null, 1)))
                .isInstanceOf(InvalidQueryException.class)
                .extracting(e -> ((InvalidQueryException) e).parameter()).isEqualTo("from");
    }

    @Test
    void aTimeThePlatformCannotStoreNamesItsParameterAndIsNeverRead() {
        for (Instant unstorable : List.of(Instant.MIN, Instant.MAX, Instant.parse("-9999-01-01T00:00:00Z"))) {
            assertThatThrownBy(() -> pages.page(userId, new Query(null, unstorable, null, null, 1)))
                    .isInstanceOf(InvalidQueryException.class)
                    .extracting(e -> ((InvalidQueryException) e).parameter()).isEqualTo("from");
            assertThatThrownBy(() -> pages.page(userId, new Query(null, null, unstorable, null, 1)))
                    .isInstanceOf(InvalidQueryException.class)
                    .extracting(e -> ((InvalidQueryException) e).parameter()).isEqualTo("to");
        }
        verifyNoInteractions(reader);
    }

    @Test
    void onlyAChargeIsShownNegatedAndEveryStoredKindHasAType() {
        assertThat(LedgerEntryType.ofKind("purchase").signed(7)).isEqualTo(7);
        assertThat(LedgerEntryType.ofKind("topup")).isEqualTo(LedgerEntryType.PURCHASE);
        assertThat(LedgerEntryType.PURCHASE.kinds()).containsExactly("purchase", "topup");
        assertThat(LedgerEntryType.ofKind("reversal").signed(-7)).isEqualTo(-7);
        assertThat(LedgerEntryType.ofKind("debit").signed(7)).isEqualTo(-7);
        assertThat(LedgerEntryType.ofKind("grant").signed(7)).isEqualTo(7);
        assertThat(LedgerEntryType.ofKind("refund").signed(7)).isEqualTo(7);
        assertThat(LedgerEntryType.ofKind("adjustment").signed(-7)).isEqualTo(-7);
        assertThat(LedgerEntryType.ofKind("plan").signed(7)).isEqualTo(7);
        assertThat(LedgerEntryType.ofKind("expiry").signed(-7)).isEqualTo(-7);
        assertThatThrownBy(() -> LedgerEntryType.ofKind("other")).isInstanceOf(IllegalStateException.class);
    }
}

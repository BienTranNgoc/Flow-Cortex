package com.flowcortex.billing.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.ledger.LedgerDecision.ProviderFacts;
import com.flowcortex.billing.ledger.LedgerDecision.TransactionSnapshot;
import com.flowcortex.billing.ledger.PaymentTransactionRepository.EventFacts;
import com.flowcortex.billing.provider.PaymentInstrument;
import com.flowcortex.billing.provider.PaymentOrderLookup.RecordedOrder;
import com.flowcortex.billing.tax.StoredSplit;
import com.flowcortex.billing.tax.VatRateAmbiguousException;
import com.flowcortex.billing.tax.VatRateUnavailableException;
import com.flowcortex.billing.tax.VatRates;
import com.flowcortex.billing.tax.VatRatesTest;
import com.flowcortex.billing.terms.AcceptedTermsReader;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class PaymentTransactionRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID TX = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID RATE = UUID.randomUUID();
    private static final UUID REV = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final VatRates vatRates = mock(VatRates.class);
    private final PaymentTransactionRepository repo = new PaymentTransactionRepository(jdbc, vatRates);

    @Test
    void insertOpenedAndInsertHistoryCoverNullableFields() {
        OpenPayment opening = new OpenPayment(USER, "plan_purchase", "pro:monthly", "Pro", 199_000L, "momo",
                "MOMO", Optional.of(PaymentInstrument.WALLET));
        repo.insertOpened(TX, opening, "fc_0123456789abcdef0123456789abcdef", UUID.randomUUID().toString(), REV, NOW);
        repo.insertHistory(TX, null, MoneyStatus.PENDING, "opened", null, null, null, NOW);
        repo.insertHistory(TX, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, "provider_code:0", "0", "ev-1", NOW, NOW);

        verify(jdbc, times(3)).update(anyString(), any(SqlParameterSource.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void lockByOrderRefFindRecordedOrderAndEventFacts() throws Exception {
        ResultSet snapRs = mock(ResultSet.class);
        when(snapRs.getObject("id", UUID.class)).thenReturn(TX);
        when(snapRs.getString("status")).thenReturn("pending");
        when(snapRs.getLong("amount_vnd")).thenReturn(199_000L);
        when(snapRs.getTimestamp("provider_status_at")).thenReturn(Timestamp.from(NOW), (Timestamp) null);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(snapRs, 0)));

        Optional<TransactionSnapshot> snap1 = repo.lockByOrderRef("momo", "ord");
        assertThat(snap1).isPresent();
        assertThat(snap1.get().providerStatusAt()).isEqualTo(NOW);

        Optional<TransactionSnapshot> snap2 = repo.lockByOrderRef("momo", "ord");
        assertThat(snap2.get().providerStatusAt()).isNull();

        when(snapRs.getString("status")).thenReturn("bogus");
        assertThatThrownBy(() -> repo.lockByOrderRef("momo", "ord"))
                .isInstanceOf(IllegalStateException.class);

        ResultSet recRs = mock(ResultSet.class);
        when(recRs.getLong("amount_vnd")).thenReturn(50_000L);
        when(recRs.getString("merchant_code")).thenReturn("MOMO");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(recRs, 0)));

        LedgerOrderLookup lookup = new LedgerOrderLookup(repo);
        Optional<RecordedOrder> order = lookup.find("momo", "ord");
        assertThat(order).contains(new RecordedOrder(50_000L, "MOMO"));

        ResultSet factsRs = mock(ResultSet.class);
        when(factsRs.getObject("user_id", UUID.class)).thenReturn(USER);
        when(factsRs.getString("kind")).thenReturn("plan_purchase");
        when(factsRs.getString("item_ref")).thenReturn("pro:monthly");
        when(factsRs.getLong("amount_vnd")).thenReturn(199_000L);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(factsRs, 0)));

        EventFacts facts = repo.eventFacts(TX);
        assertThat(facts.userId()).isEqualTo(USER);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThatThrownBy(() -> repo.eventFacts(TX)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void applyMoveHandlesFailedSucceededAndVatFailures() {
        ProviderFacts facts = new ProviderFacts("0", "ok", "p1", "qr", NOW, "provider");
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        assertThat(repo.applyMove(TX, MoneyStatus.PENDING, MoneyStatus.FAILED, facts, NOW)).isEqualTo(1);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(108_000L);
        when(vatRates.splitAt(108_000L, NOW)).thenReturn(new StoredSplit(100_000L, 8_000L, 800, RATE));
        assertThat(repo.applyMove(TX, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, facts, NOW)).isEqualTo(1);

        doThrow(VatRatesTest.unavailable("VN", "it_services", LocalDate.of(2026, 12, 10)))
                .when(vatRates).splitAt(108_000L, NOW);
        assertThrows(VatRateUnavailableException.class,
                () -> repo.applyMove(TX, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, facts, NOW));

        doThrow(VatRatesTest.ambiguous("VN", "it_services", LocalDate.of(2026, 12, 10)))
                .when(vatRates).splitAt(108_000L, NOW);
        assertThrows(VatRateAmbiguousException.class,
                () -> repo.applyMove(TX, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, facts, NOW));
    }

    @Test
    void paymentLedgerOpenInsertsPaymentAndOpeningHistory() {
        AcceptedTermsReader terms = mock(AcceptedTermsReader.class);
        when(terms.currentPublicationId()).thenReturn(Optional.of(REV));
        PaymentLedger ledger = new PaymentLedger(repo, terms, Clock.fixed(NOW, ZoneOffset.UTC));
        OpenPayment opening = new OpenPayment(USER, "topup", "small", "Topup", 50_000L, "momo", "MOMO",
                Optional.empty());

        OpenedPayment opened = ledger.open(opening);
        assertThat(opened.transactionId()).isNotNull();
        assertThat(opened.orderRef()).startsWith("fc_");
        assertThat(opened.requestRef()).isNotBlank();
    }
}

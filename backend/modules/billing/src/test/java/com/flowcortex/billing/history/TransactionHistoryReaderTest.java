package com.flowcortex.billing.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.history.TransactionHistoryReader.Detail;
import com.flowcortex.billing.history.TransactionHistoryReader.Page;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class TransactionHistoryReaderTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID USER = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final TransactionHistoryReader reader = new TransactionHistoryReader(jdbc, java.time.Clock.systemUTC());

    private static ResultSet txRow(boolean withSucceededAt) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(TX);
        when(rs.getString("kind")).thenReturn("plan_purchase");
        when(rs.getString("description")).thenReturn("Pro monthly");
        when(rs.getLong("amount_vnd")).thenReturn(199_000L);
        when(rs.getString("status")).thenReturn("succeeded");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("succeeded_at")).thenReturn(withSucceededAt ? Timestamp.from(NOW) : null);
        when(rs.getString("order_ref")).thenReturn("fc_0123456789abcdef0123456789abcdef");
        when(rs.getString("provider")).thenReturn("momo");
        when(rs.getString("instrument")).thenReturn("qr");
        when(rs.getString("provider_pay_type")).thenReturn("qr");
        when(rs.getString("provider_transaction_id")).thenReturn("12345");
        return rs;
    }

    @SuppressWarnings("unchecked")
    @Test
    void pageHandlesSettledFlagAndNullTotal() throws Exception {
        ResultSet rs = txRow(true);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(rs, 0)));
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(1L, (Long) null);

        Page settled = reader.page(USER, HistoryQuery.parse("0", "20", "true"));
        assertThat(settled.rows()).hasSize(1);
        assertThat(settled.total()).isEqualTo(1L);

        Page all = reader.page(USER, HistoryQuery.parse("0", "20", "false"));
        assertThat(all.total()).isZero();
    }

    @SuppressWarnings("unchecked")
    @Test
    void findOwnAndFindOwnByOrderComposeTimelineAndRejectUnknownStatus() throws Exception {
        ResultSet detailRs = txRow(false);
        ResultSet eventRs = mock(ResultSet.class);
        when(eventRs.getString("from_status")).thenReturn("pending");
        when(eventRs.getString("to_status")).thenReturn("succeeded");
        when(eventRs.getString("reason")).thenReturn("paid");
        when(eventRs.getTimestamp("occurred_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0);
                    RowMapper<?> mapper = inv.getArgument(2);
                    if (sql.contains("payment_transaction_event")) {
                        return List.of(mapper.mapRow(eventRs, 0));
                    }
                    return List.of(mapper.mapRow(detailRs, 0));
                });

        Optional<Detail> byId = reader.findOwn(USER, TX);
        assertThat(byId).isPresent();
        assertThat(byId.get().succeededAt()).isNull();
        assertThat(byId.get().timeline()).isNotEmpty();

        Optional<Detail> byOrder = reader.findOwnByOrder(USER, "fc_0123456789abcdef0123456789abcdef");
        assertThat(byOrder).isPresent();

        when(eventRs.getString("to_status")).thenReturn("bogus_status");
        assertThatThrownBy(() -> reader.findOwn(USER, TX))
                .isInstanceOf(IllegalStateException.class);
    }
}

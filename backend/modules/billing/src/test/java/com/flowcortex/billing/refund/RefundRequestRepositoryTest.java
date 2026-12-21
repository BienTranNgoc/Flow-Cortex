package com.flowcortex.billing.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.refund.RefundRequestRepository.PaymentRow;
import com.flowcortex.billing.refund.RefundRequestRepository.RequestFlags;
import com.flowcortex.billing.refund.RefundRequestRepository.RequestRow;
import com.flowcortex.billing.refund.TurnStanding.CountableRequest;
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

class RefundRequestRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();
    private static final UUID REQ = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RefundRequestRepository repo = new RefundRequestRepository(jdbc);

    @SuppressWarnings("unchecked")
    private <T> void stubQuery(ResultSet rs) {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<T> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });
    }

    @Test
    void paymentReadsMapBothNonNullAndNullPaidAt() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(TX);
        when(rs.getString("kind")).thenReturn("plan_purchase");
        when(rs.getString("item_ref")).thenReturn("pro:monthly");
        when(rs.getLong("amount_vnd")).thenReturn(199_000L);
        when(rs.getString("currency")).thenReturn("VND");
        when(rs.getString("status")).thenReturn("succeeded");
        when(rs.getTimestamp("succeeded_at")).thenReturn(Timestamp.from(NOW));
        stubQuery(rs);

        Optional<PaymentRow> found = repo.findPayment(MEMBER, TX);
        assertThat(found).isPresent();
        assertThat(found.get().paidAt()).isEqualTo(NOW);

        when(rs.getTimestamp("succeeded_at")).thenReturn(null);
        assertThat(repo.lockPayment(MEMBER, TX).get().paidAt()).isNull();
        assertThat(repo.latestPlanPurchase(MEMBER)).isPresent();
    }

    @Test
    void requestReadsAndWritesMapRowsAndFlags() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(REQ);
        when(rs.getString("code")).thenReturn("HT-000001");
        when(rs.getString("status")).thenReturn("pending");
        when(rs.getString("reason")).thenReturn("reason");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("decided_at")).thenReturn(null);
        when(rs.getString("decision_note")).thenReturn(null);
        stubQuery(rs);

        assertThat(repo.latest(MEMBER, TX)).isPresent();
        assertThat(repo.pending(MEMBER, TX)).isPresent();
        Optional<RequestRow> inserted = repo.insertPending(REQ, MEMBER, TX, "reason", NOW);
        assertThat(inserted).isPresent();
        assertThat(inserted.get().decidedAt()).isNull();

        when(rs.getTimestamp("decided_at")).thenReturn(Timestamp.from(NOW));
        assertThat(repo.cancelPending(MEMBER, TX, NOW).get().decidedAt()).isEqualTo(NOW);

        ResultSet countableRs = mock(ResultSet.class);
        when(countableRs.getString("status")).thenReturn("approved");
        when(countableRs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        stubQuery(countableRs);
        List<CountableRequest> countable = repo.countableSince(MEMBER, NOW.minusSeconds(60));
        assertThat(countable).hasSize(1);

        ResultSet flagsRs = mock(ResultSet.class);
        when(flagsRs.getBoolean("rejected")).thenReturn(true);
        when(flagsRs.getBoolean("approved")).thenReturn(false);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    RowMapper<RequestFlags> mapper = inv.getArgument(2);
                    return mapper.mapRow(flagsRs, 0);
                });
        RequestFlags flags = repo.flags(MEMBER, TX);
        assertThat(flags.rejected()).isTrue();
        assertThat(flags.approved()).isFalse();

        repo.lockMember(MEMBER);
        verify(jdbc).queryForList(anyString(), any(SqlParameterSource.class));
    }
}

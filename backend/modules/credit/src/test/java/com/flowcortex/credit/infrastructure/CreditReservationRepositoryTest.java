package com.flowcortex.credit.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditReservation;
import com.flowcortex.credit.api.ReservationStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class CreditReservationRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final CreditReservationRepository repository = new CreditReservationRepository(jdbc);

    private final UUID id = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID sourceId = UUID.randomUUID();
    private final UUID scopeId = UUID.randomUUID();

    @Test
    @SuppressWarnings("unchecked")
    void reserveFindSettleAndReleaseMapRowsAndHandleEmptyResults() throws SQLException {
        ResultSet rsReserved = mockRow("reserved", 0L, true);
        ResultSet rsSettled = mockRow("settled", 25L, false);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<CreditReservation>) inv.getArgument(2)).mapRow(rsReserved, 0)))
                .thenReturn(List.of())
                .thenAnswer(inv -> List.of(((RowMapper<CreditReservation>) inv.getArgument(2)).mapRow(rsSettled, 0)))
                .thenReturn(List.of())
                .thenAnswer(inv -> List.of(((RowMapper<CreditReservation>) inv.getArgument(2)).mapRow(rsSettled, 0)))
                .thenReturn(List.of())
                .thenAnswer(inv -> List.of(((RowMapper<CreditReservation>) inv.getArgument(2)).mapRow(rsReserved, 0)))
                .thenReturn(List.of());

        assertThat(repository.reserveAtomic(id, userId, "teammate_turn", sourceId, scopeId, 50L, NOW))
                .hasValueSatisfying(r -> {
                    assertThat(r.id()).isEqualTo(id);
                    assertThat(r.settledAmount()).isNull();
                    assertThat(r.status()).isEqualTo(ReservationStatus.RESERVED);
                });
        assertThat(repository.reserveAtomic(id, userId, "teammate_turn", sourceId, scopeId, 50L, NOW)).isEmpty();

        assertThat(repository.findByIdForUpdate(id)).hasValueSatisfying(r -> {
            assertThat(r.settledAmount()).isEqualTo(25L);
            assertThat(r.status()).isEqualTo(ReservationStatus.SETTLED);
        });
        assertThat(repository.findById(id)).isEmpty();

        CreditReservation existing = new CreditReservation(
                id, userId, "teammate_turn", sourceId, scopeId, 50L, null, ReservationStatus.RESERVED, NOW, NOW);
        assertThat(repository.settleLocked(existing, 25L, UUID.randomUUID(), NOW).status())
                .isEqualTo(ReservationStatus.SETTLED);
        assertThatThrownBy(() -> repository.settleLocked(existing, 25L, UUID.randomUUID(), NOW))
                .isInstanceOf(IllegalStateException.class);

        assertThat(repository.releaseLocked(existing, NOW).status()).isEqualTo(ReservationStatus.RESERVED);
        assertThatThrownBy(() -> repository.releaseLocked(existing, NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void walletBalanceAndSpentSinceHandleEmptyAndNulls() throws SQLException {
        ResultSet balRs = mock(ResultSet.class);
        when(balRs.getLong(1)).thenReturn(77L);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of())
                .thenAnswer(inv -> List.of(((RowMapper<Long>) inv.getArgument(2)).mapRow(balRs, 0)));

        assertThat(repository.walletBalance(userId)).isZero();
        assertThat(repository.walletBalance(userId)).isEqualTo(77L);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(Class.class)))
                .thenReturn(null)
                .thenReturn(42L);

        assertThat(repository.spentSince(null, "teammate_turn", null, NOW)).isZero();
        assertThat(repository.spentSince(userId, "teammate_turn", scopeId, NOW)).isEqualTo(42L);
    }

    private ResultSet mockRow(String status, long settled, boolean settledNull) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
        when(rs.getString("source_kind")).thenReturn("teammate_turn");
        when(rs.getObject("source_id", UUID.class)).thenReturn(sourceId);
        when(rs.getObject("scope_id", UUID.class)).thenReturn(scopeId);
        when(rs.getLong("reserved_amount")).thenReturn(50L);
        when(rs.getLong("settled_amount")).thenReturn(settled);
        when(rs.wasNull()).thenReturn(settledNull);
        when(rs.getString("status")).thenReturn(status);
        Timestamp ts = Timestamp.from(NOW);
        when(rs.getTimestamp("created_at")).thenReturn(ts);
        when(rs.getTimestamp("updated_at")).thenReturn(ts);
        return rs;
    }
}

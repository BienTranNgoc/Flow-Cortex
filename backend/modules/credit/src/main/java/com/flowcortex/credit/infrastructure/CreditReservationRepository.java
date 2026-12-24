package com.flowcortex.credit.infrastructure;

import com.flowcortex.credit.api.CreditReservation;
import com.flowcortex.credit.api.ReservationStatus;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CreditReservationRepository {

    private static final String COLUMNS = "id, user_id, source_kind, source_id, scope_id, "
            + "reserved_amount, settled_amount, status, created_at, updated_at";

    private static final RowMapper<CreditReservation> ROW_MAPPER = (rs, rowNum) -> {
        long settledVal = rs.getLong("settled_amount");
        Long settledAmount = rs.wasNull() ? null : settledVal;
        return new CreditReservation(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("source_kind"),
                rs.getObject("source_id", UUID.class),
                rs.getObject("scope_id", UUID.class),
                rs.getLong("reserved_amount"),
                settledAmount,
                ReservationStatus.fromWire(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    };

    private final NamedParameterJdbcTemplate jdbc;

    CreditReservationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<CreditReservation> reserveAtomic(UUID reservationId, UUID userId, String sourceKind,
            UUID sourceId, UUID scopeId, long maxCredits, Instant now) {
        String sql = "WITH held AS ("
                + "SELECT user_id, LEAST(plan_balance, :amount) AS plan_part FROM credit_wallet "
                + "WHERE user_id = :userId AND balance >= :amount FOR UPDATE"
                + "), charged AS ("
                + "UPDATE credit_wallet w SET balance = w.balance - :amount, "
                + "plan_balance = w.plan_balance - h.plan_part FROM held h WHERE w.user_id = h.user_id "
                + "RETURNING w.user_id, h.plan_part"
                + ") INSERT INTO credit_reservation (" + COLUMNS + ", plan_amount) "
                + "SELECT :id, user_id, :sourceKind, :sourceId, :scopeId, :amount, NULL, 'reserved', :now, :now, "
                + "plan_part FROM charged RETURNING " + COLUMNS;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", reservationId)
                .addValue("userId", userId)
                .addValue("sourceKind", sourceKind)
                .addValue("sourceId", sourceId)
                .addValue("scopeId", scopeId, Types.OTHER)
                .addValue("amount", maxCredits, Types.BIGINT)
                .addValue("now", Timestamp.from(now));
        return first(jdbc.query(sql, params, ROW_MAPPER));
    }

    public long walletBalance(UUID userId) {
        List<Long> rows = jdbc.query(
                "SELECT balance FROM credit_wallet WHERE user_id = :userId",
                new MapSqlParameterSource("userId", userId),
                (rs, rowNum) -> rs.getLong(1));
        return rows.isEmpty() ? 0L : rows.getFirst();
    }

    public Optional<CreditReservation> findByIdForUpdate(UUID reservationId) {
        return first(jdbc.query(
                "SELECT " + COLUMNS + " FROM credit_reservation WHERE id = :id FOR UPDATE",
                new MapSqlParameterSource("id", reservationId),
                ROW_MAPPER));
    }

    public Optional<CreditReservation> findById(UUID reservationId) {
        return first(jdbc.query(
                "SELECT " + COLUMNS + " FROM credit_reservation WHERE id = :id",
                new MapSqlParameterSource("id", reservationId),
                ROW_MAPPER));
    }

    public CreditReservation settleLocked(CreditReservation existing, long actualCredits, UUID ledgerId, Instant now) {
        String sql = "WITH settled AS ("
                + "UPDATE credit_reservation "
                + "SET status = 'settled', settled_amount = :actualCredits, updated_at = :now "
                + "WHERE id = :id AND status = 'reserved' RETURNING " + COLUMNS + ", plan_amount"
                + "), refunded AS ("
                + "UPDATE credit_wallet w SET balance = w.balance + (s.reserved_amount - :actualCredits), "
                + "plan_balance = w.plan_balance + GREATEST(s.plan_amount - :actualCredits, 0) "
                + "FROM settled s WHERE w.user_id = s.user_id AND (s.reserved_amount - :actualCredits) > 0"
                + "), debited AS ("
                + "INSERT INTO credit_ledger (id, user_id, kind, amount, plan_amount, source_kind, source_id, scope_id, "
                + "created_at) SELECT :ledgerId, s.user_id, 'debit', :actualCredits, "
                + "LEAST(s.plan_amount, :actualCredits), s.source_kind, s.source_id, s.scope_id, :now "
                + "FROM settled s WHERE :actualCredits > 0"
                + ") SELECT " + COLUMNS + " FROM settled";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", existing.id())
                .addValue("actualCredits", actualCredits, Types.BIGINT)
                .addValue("ledgerId", ledgerId)
                .addValue("now", Timestamp.from(now));
        return first(jdbc.query(sql, params, ROW_MAPPER))
                .orElseThrow(() -> new IllegalStateException("Reservation not reserved: " + existing.id()));
    }

    public CreditReservation releaseLocked(CreditReservation existing, Instant now) {
        String sql = "WITH released AS ("
                + "UPDATE credit_reservation SET status = 'released', updated_at = :now "
                + "WHERE id = :id AND status = 'reserved' RETURNING " + COLUMNS + ", plan_amount"
                + "), refunded AS ("
                + "UPDATE credit_wallet w SET balance = w.balance + r.reserved_amount, "
                + "plan_balance = w.plan_balance + r.plan_amount FROM released r WHERE w.user_id = r.user_id"
                + ") SELECT " + COLUMNS + " FROM released";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", existing.id())
                .addValue("now", Timestamp.from(now));
        return first(jdbc.query(sql, params, ROW_MAPPER))
                .orElseThrow(() -> new IllegalStateException("Reservation not reserved: " + existing.id()));
    }

    public long spentSince(UUID userId, String sourceKind, UUID scopeId, Instant since) {
        StringBuilder filter = new StringBuilder(" AND source_kind = :sourceKind AND created_at >= :since");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("sourceKind", sourceKind)
                .addValue("since", Timestamp.from(since));
        if (userId != null) {
            filter.append(" AND user_id = :userId");
            params.addValue("userId", userId);
        }
        if (scopeId != null) {
            filter.append(" AND scope_id = :scopeId");
            params.addValue("scopeId", scopeId);
        }
        String sql = "SELECT COALESCE((SELECT SUM(amount) FROM credit_ledger WHERE kind = 'debit'" + filter + "), 0)"
                + " + COALESCE((SELECT SUM(reserved_amount) FROM credit_reservation WHERE status = 'reserved'"
                + filter + "), 0)";
        Long total = jdbc.queryForObject(sql, params, Long.class);
        return total == null ? 0L : total;
    }

    private static <T> Optional<T> first(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }
}

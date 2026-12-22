package com.flowcortex.billing.checkout;

import com.flowcortex.billing.api.PaidTopup;
import com.flowcortex.billing.api.PaidTopups;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PaidTopupRepository implements PaidTopups {

    /** Money for a held order is left out: it waits for a person and is never credited here. */
    private static final String PAID_TOPUPS = """
            SELECT t.id, t.user_id, o.credits, t.status, t.status IN ('refunded', 'disputed') AS reversed
            FROM payment_transaction t JOIN payment_checkout_order o ON o.transaction_id = t.id
            WHERE t.kind = 'topup' AND o.held_at IS NULL
                AND t.status IN ('succeeded', 'partially_refunded', 'refunded', 'disputed')
            """;

    private final NamedParameterJdbcTemplate jdbc;

    PaidTopupRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PaidTopup> find(UUID transactionId) {
        return jdbc.query(PAID_TOPUPS + " AND t.id = :id", new MapSqlParameterSource("id", transactionId),
                PaidTopupRepository::topup).stream().findFirst();
    }

    @Override
    public List<PaidTopup> unfulfilled(Instant changedBefore, int limit) {
        return jdbc.query(PAID_TOPUPS + " AND o.fulfilled_status IS DISTINCT FROM t.status"
                + " AND t.updated_at <= :changedBefore ORDER BY t.updated_at, t.id LIMIT :limit",
                new MapSqlParameterSource("changedBefore", Timestamp.from(changedBefore)).addValue("limit", limit),
                PaidTopupRepository::topup);
    }

    @Override
    public void markFulfilled(UUID transactionId, String status) {
        jdbc.update("UPDATE payment_checkout_order SET fulfilled_status = :status WHERE transaction_id = :id",
                new MapSqlParameterSource("id", transactionId).addValue("status", status));
    }

    private static PaidTopup topup(ResultSet rs, int row) throws SQLException {
        return new PaidTopup(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getLong("credits"), rs.getString("status"), rs.getBoolean("reversed"));
    }
}

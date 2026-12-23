package com.flowcortex.billing.vietqr;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads of the {@code vietqr} payments and of the notices the inbox holds for them. Opening and every status
 * move stay with the ledger.
 */
@Repository
class VietqrOrderRepository {

    private static final String SELECT = """
            SELECT id, kind, item_ref, description, amount_vnd, credits, status, order_ref, request_ref, transfer_code,
                expires_at, provider_status_at, succeeded_at, provider_transaction_id
            FROM payment_transaction WHERE provider = 'vietqr' AND\s""";

    private final NamedParameterJdbcTemplate jdbc;

    VietqrOrderRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** What the newest decided notice of an order came to; {@code amountVnd} is what it stated. */
    record DecidedNotice(String outcome, String reason, Long amountVnd) {
    }

    Optional<VietqrOrder> find(UUID member, UUID id) {
        return one("id = :id AND user_id = :member",
                new MapSqlParameterSource("id", id).addValue("member", member));
    }

    /** The member's one order still stored as pending, whether or not its time has run out. */
    Optional<VietqrOrder> findPending(UUID member) {
        return one("user_id = :member AND status = 'pending'", new MapSqlParameterSource("member", member));
    }

    Optional<VietqrOrder> findByOrderRef(String orderRef) {
        return one("order_ref = :orderRef", new MapSqlParameterSource("orderRef", orderRef));
    }

    List<VietqrOrder> findByTransferCodes(Collection<String> codes) {
        return jdbc.query(SELECT + "transfer_code IN (:codes)", new MapSqlParameterSource("codes", codes),
                (rs, row) -> order(rs));
    }

    /** The bytes of the newest accepted notice linked to the order, exactly as received. */
    Optional<byte[]> newestNoticePayload(UUID orderId) {
        return jdbc.query("""
                SELECT raw_payload FROM payment_webhook_event
                WHERE provider = 'vietqr' AND disposition = 'accepted' AND transaction_id = :id
                ORDER BY received_at DESC, id DESC LIMIT 1
                """,
                new MapSqlParameterSource("id", orderId), (rs, row) -> rs.getBytes(1)).stream().findFirst();
    }

    /** What the ledger decided for the accepted notice of a bank transaction; empty while it has not. */
    Optional<DecidedNotice> decision(String bankTransactionId) {
        return jdbc.query("""
                SELECT application_outcome, application_reason, CAST(event ->> 'amount' AS bigint) AS amount
                FROM payment_webhook_event
                WHERE provider = 'vietqr' AND disposition = 'accepted' AND provider_request_id = :id
                    AND applied_at IS NOT NULL
                """,
                new MapSqlParameterSource("id", bankTransactionId), (rs, row) -> decided(rs))
                .stream().findFirst();
    }

    /** Brings the expiry of an order just expired forward to {@code now}, so that paying it counts as late. */
    void closeAt(UUID id, Instant now) {
        jdbc.update("""
                UPDATE payment_transaction SET expires_at = :now, updated_at = :now
                WHERE id = :id AND status = 'expired' AND expires_at > :now
                """,
                new MapSqlParameterSource("id", id).addValue("now", Timestamp.from(now)));
    }

    boolean hasNotice(UUID orderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM payment_webhook_event
                    WHERE provider = 'vietqr' AND disposition = 'accepted' AND transaction_id = :id)
                """,
                new MapSqlParameterSource("id", orderId), Boolean.class));
    }

    Optional<DecidedNotice> newestDecidedNotice(UUID orderId) {
        return jdbc.query("""
                SELECT application_outcome, application_reason, CAST(event ->> 'amount' AS bigint) AS amount
                FROM payment_webhook_event
                WHERE provider = 'vietqr' AND disposition = 'accepted' AND transaction_id = :id
                    AND applied_at IS NOT NULL
                ORDER BY received_at DESC, id DESC LIMIT 1
                """,
                new MapSqlParameterSource("id", orderId), (rs, row) -> decided(rs))
                .stream().findFirst();
    }

    private static DecidedNotice decided(ResultSet rs) throws SQLException {
        return new DecidedNotice(rs.getString("application_outcome"), rs.getString("application_reason"),
                rs.getObject("amount", Long.class));
    }

    private Optional<VietqrOrder> one(String where, MapSqlParameterSource params) {
        return jdbc.query(SELECT + where, params, (rs, row) -> order(rs)).stream().findFirst();
    }

    private static VietqrOrder order(ResultSet rs) throws SQLException {
        return new VietqrOrder(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("item_ref"),
                rs.getString("description"), rs.getLong("amount_vnd"), rs.getLong("credits"),
                rs.getString("status"), rs.getString("order_ref"), rs.getString("request_ref"),
                rs.getString("transfer_code"),
                instant(rs, "expires_at"), instant(rs, "provider_status_at"), instant(rs, "succeeded_at"),
                rs.getString("provider_transaction_id"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}

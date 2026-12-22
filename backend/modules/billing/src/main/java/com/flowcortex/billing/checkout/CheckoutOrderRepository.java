package com.flowcortex.billing.checkout;

import com.flowcortex.billing.ledger.MoneyStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Orders of checkout. Every read is filtered by the member, so another member's order is never found. */
@Repository
class CheckoutOrderRepository {

    /** An answer that arrived but is not applied yet keeps the order waiting past its expiry. */
    private static final String SELECT = """
            SELECT o.transaction_id, t.order_ref, t.request_ref, o.item_ref, t.description, t.amount_vnd, o.credits,
                t.provider, t.status, t.provider_result_code, o.pay_url, t.created_at, o.expires_at,
                o.withdrawn_at IS NOT NULL AS withdrawn, o.held_at IS NOT NULL AS held,
                o.fulfilled_status IS NOT DISTINCT FROM t.status AS credited,
                o.expires_at <= :now AND NOT EXISTS (SELECT 1 FROM payment_webhook_event w
                    WHERE w.disposition = 'accepted' AND w.applied_at IS NULL
                        AND w.event -> 'reference' ->> 'operationRef' = t.order_ref) AS past_expiry
            FROM payment_checkout_order o JOIN payment_transaction t ON t.id = o.transaction_id
            WHERE o.user_id = :user
            """;

    private final NamedParameterJdbcTemplate jdbc;

    CheckoutOrderRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One member opens one order at a time; held until the surrounding transaction ends. */
    void lockMember(UUID user) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('checkout:' || :user, 0))",
                new MapSqlParameterSource("user", user.toString()));
    }

    Optional<CheckoutOrder> findByKey(UUID user, UUID idempotencyKey, Instant now) {
        return find(" AND o.idempotency_key = :key", params(user, now).addValue("key", idempotencyKey));
    }

    /** The order a new attempt for the item continues, whatever became of its payment. */
    Optional<CheckoutOrder> findUnclosed(UUID user, String itemRef, Instant now) {
        return find(" AND o.item_ref = :item AND o.closed_at IS NULL", params(user, now).addValue("item", itemRef));
    }

    Optional<CheckoutOrder> findByOrderRef(UUID user, String orderRef, Instant now) {
        return find(" AND t.order_ref = :orderRef", params(user, now).addValue("orderRef", orderRef));
    }

    void insert(UUID transactionId, UUID user, String itemRef, UUID idempotencyKey, long credits, Instant expiresAt,
            Instant now) {
        jdbc.update("""
                INSERT INTO payment_checkout_order (transaction_id, user_id, item_ref, idempotency_key, credits,
                    expires_at, created_at)
                VALUES (:id, :user, :item, :key, :credits, :expiresAt, :now)
                """,
                params(user, now).addValue("id", transactionId).addValue("item", itemRef)
                        .addValue("key", idempotencyKey).addValue("credits", credits)
                        .addValue("expiresAt", Timestamp.from(expiresAt)));
    }

    void recordPayUrl(UUID transactionId, String payUrl) {
        jdbc.update("UPDATE payment_checkout_order SET pay_url = :payUrl WHERE transaction_id = :id",
                new MapSqlParameterSource("id", transactionId).addValue("payUrl", payUrl));
    }

    /**
     * Closes the order, and withdraws it when no money arrived: it can no longer be paid or credited. False, and
     * nothing changes, while an answer to a pending payment is still to be applied, since that may be the money.
     * Call it inside a transaction: the payment row is locked first, so an answer is applied either before this
     * reads the status or after the order is withdrawn.
     */
    boolean close(UUID transactionId, Instant now) {
        MapSqlParameterSource params = new MapSqlParameterSource("id", transactionId)
                .addValue("now", Timestamp.from(now));
        jdbc.queryForList("SELECT id FROM payment_transaction WHERE id = :id FOR UPDATE", params);
        return jdbc.update("""
                UPDATE payment_checkout_order o SET closed_at = :now,
                    withdrawn_at = CASE WHEN t.status IN ('pending', 'failed', 'expired')
                        THEN CAST(:now AS timestamptz) END
                FROM payment_transaction t
                WHERE t.id = o.transaction_id AND o.transaction_id = :id AND o.closed_at IS NULL
                    AND NOT (t.status = 'pending' AND EXISTS (SELECT 1 FROM payment_webhook_event w
                        WHERE w.disposition = 'accepted' AND w.applied_at IS NULL
                            AND w.event -> 'reference' ->> 'operationRef' = t.order_ref))
                """, params) == 1;
    }

    private Optional<CheckoutOrder> find(String condition, MapSqlParameterSource params) {
        return jdbc.query(SELECT + condition, params, CheckoutOrderRepository::order).stream().findFirst();
    }

    private static MapSqlParameterSource params(UUID user, Instant now) {
        return new MapSqlParameterSource("user", user).addValue("now", Timestamp.from(now));
    }

    private static CheckoutOrder order(ResultSet rs, int row) throws SQLException {
        MoneyStatus status = MoneyStatus.fromWire(rs.getString("status"))
                .orElseThrow(() -> new IllegalStateException("A stored payment has an unknown status"));
        return new CheckoutOrder(rs.getObject("transaction_id", UUID.class), rs.getString("order_ref"),
                rs.getString("request_ref"), rs.getString("item_ref"), rs.getString("description"),
                rs.getLong("amount_vnd"), rs.getLong("credits"), rs.getString("provider"),
                CheckoutState.of(status, rs.getString("provider_result_code"), rs.getBoolean("past_expiry"),
                        rs.getBoolean("withdrawn"), rs.getBoolean("held")),
                rs.getString("pay_url"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(), rs.getBoolean("credited"));
    }
}

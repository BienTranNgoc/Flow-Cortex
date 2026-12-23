package com.flowcortex.billing.ledger;

import com.flowcortex.billing.payment.PaymentProviderEvent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The payments that wait for a person. */
@Repository
public class PaymentReviewRepository {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentReviewRepository.class);

    private final NamedParameterJdbcTemplate jdbc;

    PaymentReviewRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One review with its payment as it stands now; {@code credits} is null for a payment without an order. */
    record Row(UUID id, String reason, UUID transactionId, UUID userId, String orderRef, String description,
            long amountVnd, String status, Long credits, String resultCode, Long statedAmountVnd,
            String evidenceRef, Instant createdAt) {
    }

    /** False when this event of the payment is already kept ({@link ReviewReason#eventKey}). */
    boolean insert(UUID transactionId, ReviewReason reason, PaymentProviderEvent stated, String evidenceRef,
            Instant now) {
        return jdbc.update("""
                INSERT INTO payment_review (id, transaction_id, reason, event_key, provider_result_code,
                    stated_amount_vnd, evidence_ref, created_at)
                VALUES (:id, :transactionId, :reason, :eventKey, :resultCode, :amount, :evidenceRef, :now)
                ON CONFLICT (transaction_id, reason, event_key) DO NOTHING
                """,
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("transactionId", transactionId)
                        .addValue("reason", reason.wire()).addValue("eventKey", reason.eventKey(stated, evidenceRef))
                        .addValue("resultCode", stated.resultCode()).addValue("amount", stated.amount())
                        .addValue("evidenceRef", evidenceRef).addValue("now", Timestamp.from(now))) == 1;
    }

    /** Money for a plan that no longer fits: received, and nothing changed for it. Kept once per payment. */
    public void holdPlanPayment(UUID transactionId, long amountVnd, String evidenceRef, Instant now) {
        int kept = jdbc.update("""
                INSERT INTO payment_review (id, transaction_id, reason, event_key, stated_amount_vnd, evidence_ref,
                    created_at)
                VALUES (:id, :transactionId, :reason, 'payment', :amount, :evidenceRef, :now)
                ON CONFLICT (transaction_id, reason, event_key) DO NOTHING
                """,
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("transactionId", transactionId)
                        .addValue("reason", ReviewReason.PLAN_NOT_APPLICABLE.wire()).addValue("amount", amountVnd)
                        .addValue("evidenceRef", evidenceRef).addValue("now", Timestamp.from(now)));
        if (kept == 1) {
            LOG.error("Payment needs a person: event=billing.payment.review reason={} transaction={} evidence={}",
                    ReviewReason.PLAN_NOT_APPLICABLE.wire(), transactionId, evidenceRef);
        }
    }

    /** From here on the payment's order, if it has one, is never credited. */
    void holdOrder(UUID transactionId, Instant now) {
        jdbc.update("UPDATE payment_checkout_order SET held_at = :now WHERE transaction_id = :id AND held_at IS NULL",
                new MapSqlParameterSource("id", transactionId).addValue("now", Timestamp.from(now)));
    }

    /** Whether the payment's order was closed before any money arrived. Read it while holding the payment row. */
    boolean orderWithdrawn(UUID transactionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM payment_checkout_order "
                + "WHERE transaction_id = :id AND withdrawn_at IS NOT NULL)",
                new MapSqlParameterSource("id", transactionId), Boolean.class));
    }

    /** Newest first. */
    List<Row> page(int page, int size) {
        return jdbc.query("""
                SELECT r.id, r.reason, r.transaction_id, t.user_id, t.order_ref, t.description, t.amount_vnd,
                    t.status, o.credits, r.provider_result_code, r.stated_amount_vnd, r.evidence_ref, r.created_at
                FROM payment_review r JOIN payment_transaction t ON t.id = r.transaction_id
                LEFT JOIN payment_checkout_order o ON o.transaction_id = t.id
                ORDER BY r.created_at DESC, r.id DESC LIMIT :size OFFSET :offset
                """,
                new MapSqlParameterSource("size", size).addValue("offset", (long) page * size),
                (rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getString("reason"),
                        rs.getObject("transaction_id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getString("order_ref"), rs.getString("description"), rs.getLong("amount_vnd"),
                        rs.getString("status"), rs.getObject("credits", Long.class),
                        rs.getString("provider_result_code"), rs.getObject("stated_amount_vnd", Long.class),
                        rs.getString("evidence_ref"), rs.getTimestamp("created_at").toInstant()));
    }

    long count() {
        Long total = jdbc.queryForObject("SELECT count(*) FROM payment_review", new MapSqlParameterSource(),
                Long.class);
        return total == null ? 0 : total;
    }
}

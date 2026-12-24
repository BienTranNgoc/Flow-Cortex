package com.flowcortex.billing.history;

import com.flowcortex.billing.ledger.MoneyStatus;
import com.flowcortex.billing.ledger.OrderTiming;
import com.flowcortex.billing.ledger.Timeline;
import com.flowcortex.billing.ledger.Timeline.Composed;
import com.flowcortex.billing.ledger.Timeline.HistoryEntry;
import com.flowcortex.billing.ledger.Timeline.TimelineEvent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** A member's own payments. Every read is filtered by the caller, so another member's payment is never found. */
@Repository
public class TransactionHistoryReader {

    private static final String SETTLED = "status IN ('succeeded', 'partially_refunded', 'refunded')";

    /** A plan payment that waits for a person added no credit, so none is stated for it. */
    private static final String PLAN_HELD = "EXISTS (SELECT 1 FROM payment_review r "
            + "WHERE r.reason = 'plan_not_applicable' AND r.transaction_id = ";

    private static final String ROW_COLUMNS = "id, kind, description, amount_vnd, status, created_at, "
            + "succeeded_at, credits, provider, expires_at, provider_status_at, "
            + PLAN_HELD + "payment_transaction.id) AS plan_held, "
            + "CASE WHEN kind = 'plan_purchase' THEN split_part(item_ref, ':', 1) END AS plan_id, "
            + "(SELECT p.started_at FROM member_plan_period p WHERE p.payment_id = payment_transaction.id "
            + "AND p.started_at > p.created_at) "
            + "AS plan_started_at";

    private static final String SIMULATED_PROVIDER = "vietqr";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    TransactionHistoryReader(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** One payment of the list; {@code planStartsAt} is set only while the plan it bought waits to start. */
    public record Row(UUID id, String kind, String description, long amountVnd, String status, Instant openedAt,
            Instant succeededAt, Long credits, boolean simulated, Instant expiresAt, boolean late, String planId,
            Instant planStartsAt) {
    }

    /** One page of rows and the count of every payment the filter matches. */
    public record Page(List<Row> rows, long total) {
    }

    /** One payment with the facts the provider reported and the timeline of what happened to it. */
    public record Detail(UUID id, String kind, String description, long amountVnd, String status, Instant openedAt,
            Instant succeededAt, String orderRef, String provider, String instrument, String providerPayType,
            String providerTransactionId, String outcomeCode, Long credits, String creditStatus,
            List<TimelineEvent> timeline, boolean simulated, Instant expiresAt, boolean late, String planId,
            Instant planStartsAt) {
    }

    /** Newest first by opening time, then id; two queries on {@code idx_payment_transaction_user_created}. */
    public Page page(UUID user, HistoryQuery query) {
        String filter = query.settled() ? " AND " + SETTLED : "";
        MapSqlParameterSource params = new MapSqlParameterSource("user", user)
                .addValue("size", query.size())
                .addValue("offset", query.offset());
        Instant now = clock.instant();
        List<Row> rows = jdbc.query("SELECT " + ROW_COLUMNS + " FROM payment_transaction WHERE user_id = :user"
                + filter + " ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset", params,
                (rs, i) -> row(rs, now));
        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM payment_transaction WHERE user_id = :user" + filter, params, Long.class);
        return new Page(rows, total == null ? 0 : total);
    }

    public Optional<Detail> findOwn(UUID user, UUID transactionId) {
        return find("t.user_id = :user AND t.id = :key", user, transactionId);
    }

    public Optional<Detail> findOwnByOrder(UUID user, String orderRef) {
        return find("t.user_id = :user AND t.order_ref = :key", user, orderRef);
    }

    private Optional<Detail> find(String condition, UUID user, Object key) {
        MapSqlParameterSource params = new MapSqlParameterSource("user", user).addValue("key", key);
        Instant now = clock.instant();
        Optional<Detail> payment = jdbc.query("""
                SELECT t.id, t.kind, t.description, t.amount_vnd, t.status, t.created_at, t.succeeded_at, t.order_ref,
                    t.provider, t.instrument, t.provider_pay_type, t.provider_transaction_id, t.expires_at,
                    t.provider_status_at, t.credits, held.plan_held,
                    CASE WHEN t.kind = 'plan_purchase' THEN split_part(t.item_ref, ':', 1) END AS plan_id,
                    CASE WHEN held.plan_held THEN 'held' END AS credit_status, period.started_at AS plan_started_at
                FROM payment_transaction t
                LEFT JOIN member_plan_period period ON period.payment_id = t.id
                    AND period.started_at > period.created_at
                CROSS JOIN LATERAL (SELECT\s""" + PLAN_HELD + "t.id) AS plan_held) held WHERE " + condition,
                params, (rs, i) -> detail(rs, now)).stream().findFirst();
        return payment.map(this::withTimeline);
    }

    private Detail withTimeline(Detail payment) {
        List<HistoryEntry> history = jdbc.query("""
                SELECT from_status, to_status, reason, occurred_at FROM payment_transaction_event
                WHERE transaction_id = :id ORDER BY occurred_at, id
                """, new MapSqlParameterSource("id", payment.id()), (rs, i) -> new HistoryEntry(
                        MoneyStatus.fromWire(rs.getString("from_status")).orElse(null),
                        status(rs.getString("to_status")),
                        rs.getString("reason"),
                        rs.getTimestamp("occurred_at").toInstant()));
        Composed composed = Timeline.compose(history);
        return new Detail(payment.id(), payment.kind(), payment.description(), payment.amountVnd(), payment.status(),
                payment.openedAt(), payment.succeededAt(), payment.orderRef(), payment.provider(),
                payment.instrument(), payment.providerPayType(), payment.providerTransactionId(),
                composed.outcomeCode(), payment.credits(), payment.creditStatus(), composed.events(),
                payment.simulated(), payment.expiresAt(), payment.late(), payment.planId(), payment.planStartsAt());
    }

    private static Row row(ResultSet rs, Instant now) throws SQLException {
        Instant succeededAt = instant(rs.getTimestamp("succeeded_at"));
        Instant expiresAt = instant(rs.getTimestamp("expires_at"));
        Instant planStart = instant(rs.getTimestamp("plan_started_at"));
        return new Row(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("description"),
                rs.getLong("amount_vnd"), OrderTiming.shownStatus(rs.getString("status"), expiresAt, now),
                instant(rs.getTimestamp("created_at")), succeededAt,
                rs.getBoolean("plan_held") ? null : rs.getObject("credits", Long.class),
                SIMULATED_PROVIDER.equals(rs.getString("provider")), expiresAt,
                OrderTiming.paidLate(instant(rs.getTimestamp("provider_status_at")), succeededAt, expiresAt),
                rs.getString("plan_id"), planStart != null && planStart.isAfter(now) ? planStart : null);
    }

    private static Detail detail(ResultSet rs, Instant now) throws SQLException {
        Row row = row(rs, now);
        return new Detail(row.id(), row.kind(), row.description(), row.amountVnd(), row.status(), row.openedAt(),
                row.succeededAt(), rs.getString("order_ref"), rs.getString("provider"), rs.getString("instrument"),
                rs.getString("provider_pay_type"), rs.getString("provider_transaction_id"), null, row.credits(),
                row.planStartsAt() != null ? "scheduled" : rs.getString("credit_status"), List.of(), row.simulated(),
                row.expiresAt(), row.late(), row.planId(), row.planStartsAt());
    }

    private static MoneyStatus status(String wire) {
        return MoneyStatus.fromWire(wire)
                .orElseThrow(() -> new IllegalStateException("A stored payment history entry has an unknown status"));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}

package com.flowcortex.credit.infrastructure;

import com.flowcortex.credit.domain.CreditAdjustment;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Admin adjustments; the caller runs {@link #record} and {@link #apply} in one transaction. */
@Repository
public class CreditAdjustmentRepository {

    private final NamedParameterJdbcTemplate jdbc;

    CreditAdjustmentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<CreditAdjustment> find(UUID actorId, UUID idempotencyKey) {
        return jdbc.query("SELECT id, user_id, actor_id, amount, reason, idempotency_key, created_at "
                + "FROM credit_adjustment WHERE actor_id = :actorId AND idempotency_key = :key",
                new MapSqlParameterSource("actorId", actorId).addValue("key", idempotencyKey),
                (rs, row) -> new CreditAdjustment(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getObject("actor_id", UUID.class), rs.getLong("amount"), rs.getString("reason"),
                        rs.getObject("idempotency_key", UUID.class), rs.getTimestamp("created_at").toInstant()))
                .stream().findFirst();
    }

    /** False when the actor already used the key; a concurrent use of it is waited for. */
    public boolean record(CreditAdjustment adjustment) {
        return jdbc.update("INSERT INTO credit_adjustment (id, user_id, actor_id, amount, reason, idempotency_key, "
                + "created_at) VALUES (:id, :userId, :actorId, :amount, :reason, :key, :now) "
                + "ON CONFLICT (actor_id, idempotency_key) DO NOTHING", params(adjustment)) == 1;
    }

    /**
     * Moves the wallet and writes the ledger entry in one statement, creating the wallet of a member who has none.
     * False, with nothing moved, when the balance would go below zero.
     */
    public boolean apply(CreditAdjustment adjustment) {
        MapSqlParameterSource params = params(adjustment);
        jdbc.update("INSERT INTO credit_wallet (user_id, balance) VALUES (:userId, 0) "
                + "ON CONFLICT (user_id) DO NOTHING", params);
        // A removal takes plan credit first, as a charge does; an addition is outside the plan part.
        return jdbc.update("WITH held AS (SELECT user_id, CASE WHEN :amount < 0 THEN LEAST(plan_balance, -:amount) "
                + "ELSE 0 END AS plan_part FROM credit_wallet "
                + "WHERE user_id = :userId AND balance + :amount >= 0 FOR UPDATE), "
                + "moved AS (UPDATE credit_wallet w SET balance = w.balance + :amount, "
                + "plan_balance = w.plan_balance - h.plan_part FROM held h WHERE w.user_id = h.user_id "
                + "RETURNING w.user_id) "
                + "INSERT INTO credit_ledger (id, user_id, kind, amount, created_at) "
                + "SELECT :id, user_id, 'adjustment', :amount, :now FROM moved", params) == 1;
    }

    private static MapSqlParameterSource params(CreditAdjustment adjustment) {
        return new MapSqlParameterSource("id", adjustment.id())
                .addValue("userId", adjustment.userId())
                .addValue("actorId", adjustment.actorId())
                .addValue("amount", adjustment.amount())
                .addValue("reason", adjustment.reason())
                .addValue("key", adjustment.idempotencyKey())
                .addValue("now", Timestamp.from(adjustment.createdAt()));
    }
}

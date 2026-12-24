package com.flowcortex.credit.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The credits of plan payments and the wallet parts they move. */
@Repository
public class PlanCreditRepository {

    private final NamedParameterJdbcTemplate jdbc;

    PlanCreditRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A wallet's whole balance and the part of it that came from a plan. */
    public record Wallet(long balance, long planBalance) {
    }

    /** What one plan payment granted, what it carried over and what it removed. */
    public record Grant(long credits, long carried, long expired) {
    }

    /** The plan credit removed at the end of one period. */
    public record Expiry(UUID periodId, long amount) {
    }

    public Wallet wallet(UUID userId) {
        return jdbc.query("SELECT balance, plan_balance FROM credit_wallet WHERE user_id = :userId",
                new MapSqlParameterSource("userId", userId),
                (rs, row) -> new Wallet(rs.getLong("balance"), rs.getLong("plan_balance")))
                .stream().findFirst().orElse(new Wallet(0, 0));
    }

    /** Creates the wallet when missing and holds its row until the transaction ends. */
    public Wallet lockWallet(UUID userId) {
        MapSqlParameterSource params = new MapSqlParameterSource("userId", userId);
        jdbc.update("INSERT INTO credit_wallet (user_id, balance) VALUES (:userId, 0) "
                + "ON CONFLICT (user_id) DO NOTHING", params);
        return jdbc.queryForObject("SELECT balance, plan_balance FROM credit_wallet WHERE user_id = :userId "
                + "FOR UPDATE", params, (rs, row) -> new Wallet(rs.getLong("balance"), rs.getLong("plan_balance")));
    }

    public Optional<Grant> findGrant(UUID userId, UUID paymentId) {
        return jdbc.query("SELECT credits, carried, expired FROM plan_credit_grant "
                + "WHERE payment_id = :paymentId AND user_id = :userId",
                new MapSqlParameterSource("paymentId", paymentId).addValue("userId", userId),
                (rs, row) -> new Grant(rs.getLong("credits"), rs.getLong("carried"), rs.getLong("expired")))
                .stream().findFirst();
    }

    /**
     * Records the grant, sets the wallet and writes the ledger. The caller holds the wallet through
     * {@link #lockWallet} and has found no grant of this payment.
     */
    public void grant(UUID paymentId, UUID userId, long credits, long carried, long expired, Instant now) {
        MapSqlParameterSource params = new MapSqlParameterSource("paymentId", paymentId)
                .addValue("userId", userId)
                .addValue("credits", credits)
                .addValue("carried", carried)
                .addValue("expired", expired)
                .addValue("grantId", UUID.randomUUID())
                .addValue("expiryId", UUID.randomUUID())
                .addValue("now", Timestamp.from(now));
        jdbc.update("INSERT INTO plan_credit_grant (payment_id, user_id, credits, carried, expired, created_at) "
                + "VALUES (:paymentId, :userId, :credits, :carried, :expired, :now)", params);
        jdbc.update("UPDATE credit_wallet SET balance = balance + :credits - :expired, "
                + "plan_balance = :credits + :carried WHERE user_id = :userId", params);
        jdbc.update("INSERT INTO credit_ledger (id, user_id, kind, amount, source_kind, source_id, created_at) "
                + "VALUES (:grantId, :userId, 'plan', :credits, 'payment', :paymentId, :now)", params);
        if (expired > 0) {
            jdbc.update("INSERT INTO credit_ledger (id, user_id, kind, amount, source_kind, source_id, created_at) "
                    + "VALUES (:expiryId, :userId, 'expiry', -:expired, 'payment', :paymentId, :now)", params);
        }
    }

    /**
     * Removes {@code amount} from the plan part under the ended period. The caller holds the wallet through
     * {@link #lockWallet} and has read the amount from it.
     */
    public void expire(UUID userId, UUID periodId, long amount, Instant now) {
        MapSqlParameterSource params = new MapSqlParameterSource("userId", userId)
                .addValue("periodId", periodId)
                .addValue("amount", amount)
                .addValue("id", UUID.randomUUID())
                .addValue("now", Timestamp.from(now));
        jdbc.update("UPDATE credit_wallet SET balance = balance - :amount, plan_balance = plan_balance - :amount "
                + "WHERE user_id = :userId", params);
        jdbc.update("INSERT INTO credit_ledger (id, user_id, kind, amount, source_kind, source_id, created_at) "
                + "VALUES (:id, :userId, 'expiry', -:amount, 'plan_period', :periodId, :now)", params);
    }

    /** The sum of the removals under the period; empty while there is none. */
    public Optional<Expiry> expiryOf(UUID userId, UUID periodId) {
        Long amount = jdbc.queryForObject("SELECT COALESCE(-SUM(amount), 0) FROM credit_ledger "
                + "WHERE user_id = :userId AND kind = 'expiry' AND source_kind = 'plan_period' "
                + "AND source_id = :periodId",
                new MapSqlParameterSource("userId", userId).addValue("periodId", periodId), Long.class);
        return amount == null || amount == 0 ? Optional.empty() : Optional.of(new Expiry(periodId, amount));
    }

    public List<UUID> withPlanCredit(UUID after, int limit) {
        return jdbc.queryForList("SELECT user_id FROM credit_wallet WHERE plan_balance > 0 AND user_id > :after "
                + "ORDER BY user_id LIMIT :limit",
                new MapSqlParameterSource("after", after).addValue("limit", limit), UUID.class);
    }
}

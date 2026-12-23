package com.flowcortex.credit.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Credit bought with a payment and taken back when it is reversed, each at most once per payment. */
@Repository
public class CreditPurchaseRepository {

    private final NamedParameterJdbcTemplate jdbc;

    CreditPurchaseRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Writes the ledger entry and moves the wallet in one statement, creating the wallet if needed. False when the
     * payment's credit was already added; a concurrent second call waits on the unique index, then does nothing.
     */
    public boolean credit(UUID paymentId, UUID userId, long credits, Instant now) {
        return jdbc.update("WITH bought AS (INSERT INTO credit_ledger (id, user_id, kind, amount, source_kind, "
                + "source_id, created_at) VALUES (:id, :userId, 'purchase', :credits, 'payment', :paymentId, :now) "
                + "ON CONFLICT (source_id, kind) WHERE kind IN ('purchase', 'reversal') DO NOTHING "
                + "RETURNING user_id, amount) "
                + "INSERT INTO credit_wallet (user_id, balance) SELECT user_id, amount FROM bought "
                + "ON CONFLICT (user_id) DO UPDATE SET balance = credit_wallet.balance + EXCLUDED.balance",
                params(paymentId, userId, credits, now)) == 1;
    }

    /**
     * Takes back the payment's credit, at most what the wallet holds, and records what was missing. Empty when the
     * payment was already reversed, else the shortfall. Call it inside a transaction, after {@link #credit}.
     */
    public OptionalLong reverse(UUID paymentId, UUID userId, long credits, Instant now) {
        MapSqlParameterSource params = params(paymentId, userId, credits, now);
        Long balance = jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = :userId FOR UPDATE",
                params, Long.class);
        long taken = Math.min(balance == null ? 0 : balance, credits);
        params.addValue("taken", taken).addValue("shortfall", credits - taken);
        int recorded = jdbc.update("INSERT INTO credit_purchase_reversal (payment_id, user_id, credits, taken, "
                + "shortfall, created_at) VALUES (:paymentId, :userId, :credits, :taken, :shortfall, :now) "
                + "ON CONFLICT (payment_id) DO NOTHING", params);
        if (recorded == 0) {
            return OptionalLong.empty();
        }
        if (taken > 0) {
            // Bought credit is taken back, so it comes out of what is outside the plan part first.
            jdbc.update("UPDATE credit_wallet SET balance = balance - :taken, "
                    + "plan_balance = LEAST(plan_balance, balance - :taken) WHERE user_id = :userId", params);
            jdbc.update("INSERT INTO credit_ledger (id, user_id, kind, amount, source_kind, source_id, created_at) "
                    + "VALUES (:id, :userId, 'reversal', -:taken, 'payment', :paymentId, :now)", params);
        }
        return OptionalLong.of(credits - taken);
    }

    private static MapSqlParameterSource params(UUID paymentId, UUID userId, long credits, Instant now) {
        return new MapSqlParameterSource("id", UUID.randomUUID())
                .addValue("paymentId", paymentId)
                .addValue("userId", userId)
                .addValue("credits", credits)
                .addValue("now", Timestamp.from(now));
    }
}

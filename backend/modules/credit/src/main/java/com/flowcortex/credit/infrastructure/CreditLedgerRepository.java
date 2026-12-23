package com.flowcortex.credit.infrastructure;

import com.flowcortex.credit.domain.CreditLedgerEntry;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every balance change is ONE statement that moves the wallet and writes its ledger row together,
 * decided by row count, never read-then-write: the wallet's {@code balance >= :amount} condition
 * stops an overdraft when two charges race, and the partial unique indexes on the ledger make a
 * repeated refund or grant change nothing.
 */
public interface CreditLedgerRepository extends JpaRepository<CreditLedgerEntry, UUID> {

    /**
     * Takes {@code amount} from the wallet, plan credit first, only if it holds that much; {@code 1} when charged,
     * {@code 0} when not.
     */
    @Modifying
    @Query(value = "WITH held AS (SELECT user_id, LEAST(plan_balance, :amount) AS plan_part FROM credit_wallet "
            + "WHERE user_id = :userId AND balance >= :amount FOR UPDATE), "
            + "charged AS (UPDATE credit_wallet w SET balance = w.balance - :amount, "
            + "plan_balance = w.plan_balance - h.plan_part FROM held h WHERE w.user_id = h.user_id "
            + "RETURNING w.user_id, h.plan_part) "
            + "INSERT INTO credit_ledger (id, user_id, run_id, run_step_id, attempt, kind, amount, plan_amount, "
            + "created_at) SELECT :id, user_id, :runId, :runStepId, :attempt, 'debit', :amount, plan_part, :now "
            + "FROM charged",
            nativeQuery = true)
    int debit(@Param("id") UUID id, @Param("userId") UUID userId, @Param("runId") UUID runId,
            @Param("runStepId") UUID runStepId, @Param("attempt") short attempt, @Param("amount") long amount,
            @Param("now") Instant now);

    /**
     * Gives back the debit of one attempt of the step; {@code 1} when refunded, {@code 0} when that
     * attempt was never charged or is already refunded (a concurrent second call waits on the unique
     * index, then does nothing).
     */
    @Modifying
    @Query(value = "WITH refunded AS (INSERT INTO credit_ledger (id, user_id, run_id, run_step_id, attempt, kind, "
            + "amount, plan_amount, created_at) SELECT :id, d.user_id, d.run_id, d.run_step_id, d.attempt, 'refund', "
            + "d.amount, d.plan_amount, :now FROM credit_ledger d "
            + "WHERE d.run_step_id = :runStepId AND d.attempt = :attempt AND d.kind = 'debit' "
            + "ON CONFLICT (run_step_id, attempt, kind) WHERE run_step_id IS NOT NULL DO NOTHING "
            + "RETURNING user_id, amount, plan_amount) "
            + "UPDATE credit_wallet w SET balance = w.balance + r.amount, plan_balance = w.plan_balance + r.plan_amount "
            + "FROM refunded r WHERE w.user_id = r.user_id",
            nativeQuery = true)
    int refund(@Param("id") UUID id, @Param("runStepId") UUID runStepId, @Param("attempt") short attempt,
            @Param("now") Instant now);

    /** The one signup grant, creating the wallet if needed; {@code 1} when granted, {@code 0} when already granted. */
    @Modifying
    @Query(value = "WITH granted AS (INSERT INTO credit_ledger (id, user_id, kind, amount, created_at) "
            + "VALUES (:id, :userId, 'grant', :amount, :now) "
            + "ON CONFLICT (user_id) WHERE kind = 'grant' DO NOTHING RETURNING user_id, amount) "
            + "INSERT INTO credit_wallet (user_id, balance) SELECT user_id, amount FROM granted "
            + "ON CONFLICT (user_id) DO UPDATE SET balance = credit_wallet.balance + EXCLUDED.balance",
            nativeQuery = true)
    int grant(@Param("id") UUID id, @Param("userId") UUID userId, @Param("amount") long amount,
            @Param("now") Instant now);

    /**
     * The one top-up of a payment, creating the wallet if needed; {@code 1} when added, {@code 0} when that
     * payment was already credited.
     */
    @Modifying
    @Query(value = "WITH bought AS (INSERT INTO credit_ledger "
            + "(id, user_id, kind, amount, source_kind, source_id, created_at) "
            + "VALUES (:id, :userId, 'topup', :amount, 'payment', :paymentId, :now) "
            + "ON CONFLICT (source_id) WHERE kind = 'topup' DO NOTHING RETURNING user_id, amount) "
            + "INSERT INTO credit_wallet (user_id, balance) SELECT user_id, amount FROM bought "
            + "ON CONFLICT (user_id) DO UPDATE SET balance = credit_wallet.balance + EXCLUDED.balance",
            nativeQuery = true)
    int topup(@Param("id") UUID id, @Param("userId") UUID userId, @Param("paymentId") UUID paymentId,
            @Param("amount") long amount, @Param("now") Instant now);

    /** The credits the payment added to this member's wallet; empty when it added none to it. */
    @Query(value = "SELECT amount FROM credit_ledger "
            + "WHERE kind = 'topup' AND source_id = :paymentId AND user_id = :userId", nativeQuery = true)
    Optional<Long> findTopupAmount(@Param("userId") UUID userId, @Param("paymentId") UUID paymentId);

    Optional<CreditLedgerEntry> findByRunStepIdAndAttemptAndKind(UUID runStepId, short attempt, String kind);

    @Query("SELECT COALESCE(SUM(CASE WHEN e.kind = 'debit' THEN e.amount ELSE -e.amount END), 0) "
            + "FROM CreditLedgerEntry e WHERE e.runId = :runId AND e.kind IN ('debit', 'refund')")
    long sumChargedForRun(@Param("runId") UUID runId);

    /** One run's net charge: debits minus refunds. */
    interface RunCharge {

        UUID getRunId();

        long getCharged();
    }

    @Query(value = "SELECT run_id AS runId, SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END) AS charged "
            + "FROM credit_ledger WHERE run_id IN (:runIds) AND kind IN ('debit', 'refund') GROUP BY run_id",
            nativeQuery = true)
    List<RunCharge> sumChargedForRuns(@Param("runIds") Collection<UUID> runIds);

    /** One run step's net charge over all its attempts: debits minus refunds. */
    interface StepCharge {

        UUID getRunStepId();

        long getCharged();
    }

    @Query(value = "SELECT run_step_id AS runStepId, "
            + "SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END) AS charged "
            + "FROM credit_ledger WHERE run_id = :runId AND run_step_id IS NOT NULL AND kind IN ('debit', 'refund') "
            + "GROUP BY run_step_id", nativeQuery = true)
    List<StepCharge> sumChargedForRunSteps(@Param("runId") UUID runId);

    @Query(value = "SELECT run_id AS runId, SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END) AS charged "
            + "FROM credit_ledger WHERE user_id = :userId AND created_at >= :since AND run_id IS NOT NULL "
            + "AND kind IN ('debit', 'refund') GROUP BY run_id", nativeQuery = true)
    List<RunCharge> sumChargedForRunsOf(@Param("userId") UUID userId, @Param("since") Instant since);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM CreditLedgerEntry e WHERE e.userId = :userId AND e.kind IN :kinds")
    long sumByUserIdAndKindIn(@Param("userId") UUID userId, @Param("kinds") Collection<String> kinds);
}

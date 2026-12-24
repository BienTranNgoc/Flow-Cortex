package com.flowcortex.credit.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * One movement of credits: a signup {@code grant}, a step's {@code debit}, its {@code refund}, an admin's
 * {@code adjustment}, a VietQR {@code topup}, a paid {@code plan} and the {@code expiry} of unspent plan credit.
 * A {@code purchase} and its {@code reversal} are only read: nothing writes them any more. Append-only;
 * {@code amount} is positive and the kind gives the direction, except that an adjustment that took credit away, a
 * reversal and an expiry are negative.
 */
@Entity
@Table(name = "credit_ledger")
public class CreditLedgerEntry {

    public static final String GRANT = "grant";
    public static final String DEBIT = "debit";
    public static final String REFUND = "refund";
    public static final String ADJUSTMENT = "adjustment";
    public static final String PURCHASE = "purchase";
    public static final String REVERSAL = "reversal";
    public static final String TOPUP = "topup";
    public static final String PLAN = "plan";
    public static final String EXPIRY = "expiry";

    /**
     * Kinds whose amounts sum to the credit a member was given, less what was taken back or expired; a refund only
     * returns a charge.
     */
    public static final Set<String> CREDITING_KINDS =
            Set.of(GRANT, ADJUSTMENT, PURCHASE, REVERSAL, TOPUP, PLAN, EXPIRY);

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "run_id", updatable = false)
    private UUID runId;

    @Column(name = "run_step_id", updatable = false)
    private UUID runStepId;

    @Column(name = "attempt", nullable = false, updatable = false)
    private short attempt;

    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private String kind;

    @Column(name = "amount", nullable = false, updatable = false)
    private long amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CreditLedgerEntry() {
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getRunId() {
        return runId;
    }

    public UUID getRunStepId() {
        return runStepId;
    }

    public short getAttempt() {
        return attempt;
    }

    public String getKind() {
        return kind;
    }

    public long getAmount() {
        return amount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

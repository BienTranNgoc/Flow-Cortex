package com.flowcortex.workflow.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What became of each attempt of a delivery step. A row is committed before the message leaves, so an attempt whose
 * process died in between is found as {@code sending} by the next one.
 */
@Component
class DeliveryLedger {

    static final Duration LIMIT_WINDOW = Duration.ofHours(24);

    /** What an attempt may do. */
    enum Permit {
        SEND,
        /** Send, and tell the member an earlier attempt may have arrived too. */
        SEND_AGAIN,
        /** Send what an earlier run already delivered, because the member agreed to, and say so. */
        SEND_REPEAT,
        /** The message was delivered and nobody agreed to repeat it; nothing may be sent. */
        ALREADY_SENT,
        /** An earlier attempt ended without anybody learning its result; nothing may be sent by this one. */
        UNCLEAR,
        LIMIT_REACHED
    }

    /** How a permitted attempt ended. */
    enum Outcome {
        SENT, UNCLEAR, FAILED
    }

    private static final String LOCK = "SELECT pg_advisory_xact_lock(hashtext(?))";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;

    DeliveryLedger(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** The step's root, and what the member agreed to: on its run or on any run that called it. */
    private static final String AGREED = """
            WITH RECURSIVE callers(parent_run_id, parent_step_attempt, repeat_confirmed_at) AS (
                SELECT parent_run_id, parent_step_attempt, repeat_confirmed_at FROM workflow_run WHERE id = ?
                UNION ALL
                SELECT run.parent_run_id, run.parent_step_attempt, run.repeat_confirmed_at
                FROM workflow_run run JOIN callers ON run.id = callers.parent_run_id
            )
            SELECT (SELECT COALESCE(origin_step_id, id) FROM run_step WHERE id = ?) AS origin,
                   max(repeat_confirmed_at) AS confirmed_at,
                   COALESCE(max(parent_step_attempt), 1) > 1 AS call_retried
            FROM callers
            """;

    private record Agreed(UUID origin, Instant confirmedAt, boolean callRetried) {

        boolean covers(OfOtherRun delivery) {
            return confirmedAt != null && !delivery.createdAt().isAfter(confirmedAt);
        }
    }

    private record OfOtherRun(String status, Instant createdAt) {
    }

    /**
     * Decides whether an attempt may send and, when it may, records it as {@code sending}. The lock is held per member
     * and channel until the row commits, so two starts at once cannot both take the last place of the day.
     *
     * <p>What another run of the same step sent, or may have sent, counts as an earlier attempt of this one unless
     * the member agreed to repeat it after it was sent.
     *
     * @param dailyLimit the most messages of this channel in {@link #LIMIT_WINDOW}, 0 for no limit
     */
    Permit begin(StepContext step, UUID ownerId, String channel, int dailyLimit) {
        return ownTransaction.execute(status -> {
            jdbc.query(LOCK, rows -> { }, "delivery:" + channel + ":" + ownerId);
            List<String> earlier = jdbc.queryForList("SELECT status FROM workflow_delivery WHERE run_step_id = ?",
                    String.class, step.stepId());
            if (earlier.contains("sent")) {
                return Permit.ALREADY_SENT;
            }
            if (earlier.contains("sending")) {
                jdbc.update("UPDATE workflow_delivery SET status = 'unclear', finished_at = now() "
                        + "WHERE run_step_id = ? AND status = 'sending'", step.stepId());
                return Permit.UNCLEAR;
            }
            Agreed agreed = agreed(step);
            List<OfOtherRun> others = ofOtherRuns(step, agreed.origin());
            List<String> unagreed = others.stream().filter(other -> !agreed.covers(other)).map(OfOtherRun::status)
                    .toList();
            if (unagreed.contains("sent")) {
                return Permit.ALREADY_SENT;
            }
            if (unagreed.contains("sending")) {
                jdbc.update("UPDATE workflow_delivery SET status = 'unclear', finished_at = now() "
                        + "WHERE origin_step_id = ? AND run_step_id <> ? AND status = 'sending'", agreed.origin(),
                        step.stepId());
                return Permit.UNCLEAR;
            }
            // A retry of this step, or of the step that called its run, is the member's answer to an unclear one.
            if (unagreed.contains("unclear") && step.attempt() == 1 && !agreed.callRetried()) {
                return Permit.UNCLEAR;
            }
            Instant now = Instant.now();
            if (dailyLimit > 0 && sentSince(ownerId, channel, now.minus(LIMIT_WINDOW)) >= dailyLimit) {
                return Permit.LIMIT_REACHED;
            }
            jdbc.update("INSERT INTO workflow_delivery "
                            + "(id, run_step_id, origin_step_id, attempt, run_id, owner_id, channel, status, "
                            + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'sending', ?)",
                    UUID.randomUUID(), step.stepId(), agreed.origin(), step.attempt(), step.runId(), ownerId, channel,
                    Timestamp.from(now));
            if (others.stream().anyMatch(other -> other.status().equals("sent"))) {
                return Permit.SEND_REPEAT;
            }
            return earlier.contains("unclear") || !others.isEmpty() ? Permit.SEND_AGAIN : Permit.SEND;
        });
    }

    private Agreed agreed(StepContext step) {
        return jdbc.queryForObject(AGREED, (row, index) -> {
            Timestamp confirmedAt = row.getTimestamp("confirmed_at");
            return new Agreed(row.getObject("origin", UUID.class),
                    confirmedAt == null ? null : confirmedAt.toInstant(), row.getBoolean("call_retried"));
        }, step.runId(), step.stepId());
    }

    /** What the other runs of the step with this origin sent or may have sent; one that failed sent nothing. */
    private List<OfOtherRun> ofOtherRuns(StepContext step, UUID origin) {
        return jdbc.query("SELECT status, created_at FROM workflow_delivery "
                        + "WHERE origin_step_id = ? AND run_step_id <> ? AND status <> 'failed'",
                (row, index) -> new OfOtherRun(row.getString("status"), row.getTimestamp("created_at").toInstant()),
                origin, step.stepId());
    }

    /** Every attempt that may have left counts; only one the channel refused does not. */
    private int sentSince(UUID ownerId, String channel, Instant since) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM workflow_delivery "
                        + "WHERE owner_id = ? AND channel = ? AND created_at > ? AND status <> 'failed'",
                Integer.class, ownerId, channel, Timestamp.from(since));
        return count == null ? 0 : count;
    }

    void finish(StepContext step, Outcome outcome) {
        ownTransaction.executeWithoutResult(status -> jdbc.update(
                "UPDATE workflow_delivery SET status = ?, finished_at = now() WHERE run_step_id = ? AND attempt = ?",
                switch (outcome) {
                    case SENT -> "sent";
                    case UNCLEAR -> "unclear";
                    case FAILED -> "failed";
                }, step.stepId(), step.attempt()));
    }
}

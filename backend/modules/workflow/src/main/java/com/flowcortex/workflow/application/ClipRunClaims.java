package com.flowcortex.workflow.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A member's daily clip-run allowance. A claim is inserted when a start passes the guard and linked to its run when
 * the run is saved; one that is never linked stops counting after {@link #UNLINKED_HOLD}.
 */
@Component
class ClipRunClaims {

    static final Duration UNLINKED_HOLD = Duration.ofMinutes(5);

    private static final String LOCK = "SELECT pg_advisory_xact_lock(hashtext(?))";
    private static final String LOCK_PREFIX = "clip-claim:";

    private static final String COUNT = """
            SELECT count(*) FROM clip_run_claim c
            LEFT JOIN workflow_run r ON r.id = c.run_id
            WHERE c.owner_id = ? AND c.claimed_at >= ?
              AND (
                (c.run_id IS NULL AND c.claimed_at > ?)
                OR (c.run_id IS NOT NULL AND NOT (
                    r.status = 'error' AND EXISTS (
                        SELECT 1 FROM run_step s
                        WHERE s.run_id = r.id AND s.type = 'generate_video' AND s.error_code = ANY (?))))
              )
            """;

    private static final String LINK = """
            UPDATE clip_run_claim SET run_id = ?
            WHERE id = (
                SELECT id FROM clip_run_claim
                WHERE owner_id = ? AND run_id IS NULL AND claimed_at > ?
                ORDER BY claimed_at
                LIMIT 1 FOR UPDATE SKIP LOCKED)
              AND NOT EXISTS (SELECT 1 FROM clip_run_claim WHERE run_id = ?)
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;

    ClipRunClaims(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** The places in use since {@code dayStart}: in-flight claims, and linked runs that did not fail on the service's side. */
    int count(UUID ownerId, Instant dayStart, Instant now) {
        Integer counted = jdbc.query(connection -> {
            var statement = connection.prepareStatement(COUNT);
            statement.setObject(1, ownerId);
            statement.setTimestamp(2, Timestamp.from(dayStart));
            statement.setTimestamp(3, Timestamp.from(now.minus(UNLINKED_HOLD)));
            statement.setArray(4, connection.createArrayOf("text", ClipServiceFailures.CODES.toArray()));
            return statement;
        }, rows -> rows.next() ? rows.getInt(1) : 0);
        return counted == null ? 0 : counted;
    }

    /**
     * Takes one place when fewer than {@code limit} are in use. The member's lock is held until the claim commits, so a
     * second concurrent start counts after the first claim is visible.
     */
    boolean claimIfBelow(UUID ownerId, int limit, Instant dayStart, Instant now) {
        return Boolean.TRUE.equals(ownTransaction.execute(status -> {
            jdbc.query(LOCK, rows -> { }, LOCK_PREFIX + ownerId);
            if (count(ownerId, dayStart, now) >= limit) {
                return false;
            }
            jdbc.update("INSERT INTO clip_run_claim (id, owner_id, claimed_at) VALUES (?, ?, ?)",
                    UUID.randomUUID(), ownerId, Timestamp.from(now));
            return true;
        }));
    }

    /** Attaches the member's oldest recent unlinked claim to a run that holds none yet; false when it does nothing. */
    boolean link(UUID runId, UUID ownerId, Instant now) {
        return jdbc.update(LINK, runId, ownerId, Timestamp.from(now.minus(UNLINKED_HOLD)), runId) == 1;
    }
}

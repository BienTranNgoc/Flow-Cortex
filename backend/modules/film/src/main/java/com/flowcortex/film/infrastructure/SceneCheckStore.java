package com.flowcortex.film.infrastructure;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.domain.SceneCheck.Judgement;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes what was seen in the clips; {@link FilmStore} reads it with the film. Every write is conditional, asks for a
 * film outside the Trash and changes neither the film nor a try of it. A check is written only while it is still the
 * same ask of its clip.
 * <p>
 * Locks are taken in the order of {@link FilmStore}, then the check, then the day's count.
 */
@Repository
public class SceneCheckStore {

    /** What a press came to; {@code DAY_FULL} stored nothing. */
    public enum Asked {
        ASKED, NOTHING, DAY_FULL
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Of a check no server ended in time. */
    private static final String TOO_LATE = "check_timeout";
    /** The open check of one ask of a film that is not in the Trash, as SQL. */
    private static final String THIS_ASK = """
            WHERE take_id = :take AND asked_at = :asked AND ended_at IS NULL
              AND EXISTS (SELECT 1 FROM film f WHERE f.id = film_id AND f.deleted_at IS NULL)""";

    private final NamedParameterJdbcTemplate jdbc;

    SceneCheckStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Has these clips of the film checked: those never asked for, and those without a result while they may be asked
     * for again. They count against the owner's {@code day}; when they are more than {@code perDay} leaves, none is.
     */
    @Transactional
    public Asked ask(Film film, List<UUID> clips, LocalDate day, int perDay, Instant now) {
        MapSqlParameterSource of = new MapSqlParameterSource("film", film.id())
                .addValue("owner", film.ownerId()).addValue("day", day).addValue("limit", perDay)
                .addValue("now", Timestamp.from(now)).addValue("asks", SceneCheck.MOST_ASKS)
                .addValue("late", Timestamp.from(now.minus(SceneCheck.GIVEN_UP)));
        if (jdbc.queryForList("SELECT id FROM film WHERE id = :film AND deleted_at IS NULL FOR UPDATE", of,
                UUID.class).isEmpty()) {
            return Asked.NOTHING;
        }
        int asked = 0;
        for (UUID clip : clips) {
            asked += jdbc.update("""
                    INSERT INTO film_scene_check AS c (take_id, film_id, asked_at, asks)
                    SELECT id, film_id, CAST(:now AS timestamptz), 1 FROM film_take
                    WHERE id = :take AND film_id = :film AND item_kind = 'clip' AND status = 'succeeded'
                    ON CONFLICT (take_id) DO UPDATE SET asked_at = excluded.asked_at, asks = c.asks + 1,
                        run_id = NULL, claim = NULL, claimed_at = NULL, claims = 0, ended_at = NULL,
                        unknown_code = NULL, rules = NULL, model = NULL
                    WHERE c.findings IS NULL AND c.asks < :asks AND (c.ended_at IS NOT NULL OR c.asked_at < :late)""",
                    of.addValue("take", clip));
        }
        if (asked == 0) {
            return Asked.NOTHING;
        }
        boolean counted = jdbc.update("""
                INSERT INTO film_check_usage AS u (owner_id, day, checks)
                SELECT CAST(:owner AS uuid), CAST(:day AS date), CAST(:count AS int) WHERE :count <= :limit
                ON CONFLICT (owner_id, day) DO UPDATE SET checks = u.checks + excluded.checks
                WHERE u.checks + excluded.checks <= :limit""", of.addValue("count", asked)) == 1;
        if (!counted) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return Asked.DAY_FULL;
        }
        return Asked.ASKED;
    }

    /** Records the run that takes the clip's frames; false when the check has one or has ended. */
    public boolean running(SceneCheck check, UUID runId) {
        return jdbc.update("UPDATE film_scene_check SET run_id = :run " + THIS_ASK + " AND run_id IS NULL",
                of(check).addValue("run", runId)) == 1;
    }

    /**
     * Lets the caller ask the model about the clip as {@code claim}. False when another server is at it, two were,
     * {@code atOnce} clips of all films are being judged or too little time is left.
     */
    @Transactional
    public boolean claim(SceneCheck check, UUID claim, int atOnce, Instant now) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(:key))",
                new MapSqlParameterSource("key", "film.check"));
        return jdbc.update("UPDATE film_scene_check SET claim = :claim, claimed_at = :now, claims = claims + 1 "
                + THIS_ASK + " AND claims < :claims AND (claimed_at IS NULL OR claimed_at < :silent) "
                + "AND asked_at >= :first AND (SELECT count(*) FROM film_scene_check o "
                + "WHERE o.ended_at IS NULL AND o.claimed_at >= :silent) < :atOnce",
                of(check).addValue("claim", claim).addValue("now", Timestamp.from(now))
                        .addValue("claims", SceneCheck.MOST_CLAIMS).addValue("silent", silent(now))
                        .addValue("first", Timestamp.from(now.minus(SceneCheck.GIVEN_UP).plus(SceneCheck.CLAIM_KEPT)))
                        .addValue("atOnce", atOnce)) == 1;
    }

    /** Ends a check nobody is asking the model about, without a result; false when somebody is or it had ended. */
    public boolean end(SceneCheck check, String code, Instant now) {
        return jdbc.update("UPDATE film_scene_check SET ended_at = :now, unknown_code = :code " + THIS_ASK
                + " AND (claimed_at IS NULL OR claimed_at < :silent)",
                of(check).addValue("now", Timestamp.from(now)).addValue("code", code)
                        .addValue("silent", silent(now))) == 1;
    }

    /** Ends a check nobody is asking the model about, with what the worker found; false as for {@link #end}. */
    public boolean found(SceneCheck check, List<SceneCheck.Finding> findings, int rules, Instant now) {
        return jdbc.update("UPDATE film_scene_check SET ended_at = :now, findings = CAST(:findings AS jsonb), "
                + "rules = :rules " + THIS_ASK + " AND (claimed_at IS NULL OR claimed_at < :silent)",
                of(check).addValue("now", Timestamp.from(now)).addValue("silent", silent(now))
                        .addValue("rules", rules).addValue("findings", JSON.writeValueAsString(findings))) == 1;
    }

    /**
     * Ends the check with the judgement made under {@code claim}. False when the claim was lost or the film deleted;
     * the tokens are counted all the same, for {@code credits}.
     */
    @Transactional
    public boolean judged(UUID ownerId, SceneCheck check, UUID claim, Judgement judgement, int rules,
            BigDecimal credits, LocalDate day, Instant now) {
        boolean stored = jdbc.update("UPDATE film_scene_check SET ended_at = :now, findings = CAST(:findings AS jsonb), "
                + "unknown_code = :code, rules = :rules, model = :model " + THIS_ASK + " AND claim = :claim",
                of(check).addValue("claim", claim).addValue("now", Timestamp.from(now))
                        .addValue("findings", judgement.findings() == null ? null
                                : JSON.writeValueAsString(judgement.findings()))
                        .addValue("code", judgement.unknownCode()).addValue("rules", rules)
                        .addValue("model", judgement.model())) == 1;
        if (judgement.inputTokens() > 0 || judgement.outputTokens() > 0) {
            jdbc.update("""
                    INSERT INTO film_check_usage AS u (owner_id, day, input_tokens, output_tokens, credits)
                    VALUES (:owner, :day, :input, :output, :credits)
                    ON CONFLICT (owner_id, day) DO UPDATE SET input_tokens = u.input_tokens + excluded.input_tokens,
                        output_tokens = u.output_tokens + excluded.output_tokens,
                        credits = u.credits + excluded.credits""",
                    new MapSqlParameterSource("owner", ownerId).addValue("day", day)
                            .addValue("input", judgement.inputTokens()).addValue("output", judgement.outputTokens())
                            .addValue("credits", credits));
        }
        return stored;
    }

    /**
     * Ends the checks that are out of time and drops the open ones of deleted films, which an older server leaves.
     * Rows another caller holds are left for the next pass.
     */
    @Transactional
    public void giveUp(Instant now) {
        jdbc.update("""
                DELETE FROM film_scene_check WHERE take_id IN (
                    SELECT c.take_id FROM film_scene_check c JOIN film f ON f.id = c.film_id
                    WHERE c.ended_at IS NULL AND f.deleted_at IS NOT NULL FOR UPDATE OF c SKIP LOCKED)""",
                new MapSqlParameterSource());
        jdbc.update("""
                UPDATE film_scene_check SET ended_at = :now, unknown_code = :code WHERE take_id IN (
                    SELECT c.take_id FROM film_scene_check c JOIN film f ON f.id = c.film_id
                    WHERE c.ended_at IS NULL AND c.asked_at < :late AND f.deleted_at IS NULL
                    FOR UPDATE OF c SKIP LOCKED)""",
                new MapSqlParameterSource("now", Timestamp.from(now)).addValue("code", TOO_LATE)
                        .addValue("late", Timestamp.from(now.minus(SceneCheck.GIVEN_UP))));
    }

    /** The films with an open check, the longest waiting first. */
    public List<UUID> findOpen(int limit) {
        return jdbc.queryForList("""
                SELECT film_id FROM film_scene_check WHERE ended_at IS NULL
                GROUP BY film_id ORDER BY min(asked_at) LIMIT :limit""",
                new MapSqlParameterSource("limit", limit), UUID.class);
    }

    /** The owner's films with an open check that waits for {@code runId}, or whose run is not stored yet. */
    public List<UUID> findAwaiting(UUID ownerId, UUID runId) {
        return jdbc.queryForList("""
                SELECT DISTINCT f.id FROM film_scene_check c JOIN film f ON f.id = c.film_id
                WHERE f.owner_id = :owner AND c.ended_at IS NULL AND (c.run_id = :run OR c.run_id IS NULL)""",
                new MapSqlParameterSource("owner", ownerId).addValue("run", runId), UUID.class);
    }

    private static MapSqlParameterSource of(SceneCheck check) {
        return new MapSqlParameterSource("take", check.takeId()).addValue("asked", Timestamp.from(check.askedAt()));
    }

    /** A claim made before this moment is of a server that stopped. */
    private static Timestamp silent(Instant now) {
        return Timestamp.from(now.minus(SceneCheck.CLAIM_KEPT));
    }
}

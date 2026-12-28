package com.flowcortex.film.infrastructure;

import com.flowcortex.film.domain.LineHearing;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes what was heard in the sounds of the lines; {@link FilmStore} reads it with the film. Every write is
 * conditional and none changes the film row, so no press is decided again and no film rests later because of it.
 */
@Repository
public class LineHearingStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final NamedParameterJdbcTemplate jdbc;

    LineHearingStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Takes the hearing of a sound. False when the sound has one, {@code atOnce} of the film are open or the film is
     * in the Trash. The film row is locked, so callers at the same moment cannot pass the limit together.
     */
    @Transactional
    public boolean take(UUID filmId, UUID takeId, int atOnce, Instant now) {
        MapSqlParameterSource of = new MapSqlParameterSource("take", takeId).addValue("film", filmId)
                .addValue("atOnce", atOnce).addValue("now", Timestamp.from(now));
        if (jdbc.queryForList("SELECT id FROM film WHERE id = :film AND deleted_at IS NULL FOR UPDATE", of,
                UUID.class).isEmpty()) {
            return false;
        }
        return jdbc.update("""
                INSERT INTO film_line_hearing (take_id, film_id, started_at)
                SELECT CAST(:take AS uuid), CAST(:film AS uuid), CAST(:now AS timestamptz)
                WHERE (SELECT count(*) FROM film_line_hearing WHERE film_id = :film AND ended_at IS NULL) < :atOnce
                ON CONFLICT DO NOTHING""", of) == 1;
    }

    /** Records the run; false when the hearing has one or has ended. */
    public boolean running(UUID takeId, UUID runId) {
        return jdbc.update("""
                UPDATE film_line_hearing SET run_id = :run
                WHERE take_id = :take AND run_id IS NULL AND ended_at IS NULL""",
                new MapSqlParameterSource("take", takeId).addValue("run", runId)) == 1;
    }

    /** Ends an open hearing with its words, maybe none; false when it had ended. */
    public boolean heard(UUID takeId, List<LineHearing.Word> words, Instant now) {
        return end(takeId, null, JSON.writeValueAsString(words), now);
    }

    /** Ends an open hearing without a result; false when it had ended. */
    public boolean failed(UUID takeId, String code, Instant now) {
        return end(takeId, code, null, now);
    }

    private boolean end(UUID takeId, String code, String words, Instant now) {
        return jdbc.update("""
                UPDATE film_line_hearing SET ended_at = :now, failure_code = :code, heard = CAST(:heard AS jsonb)
                WHERE take_id = :take AND ended_at IS NULL""",
                new MapSqlParameterSource("take", takeId).addValue("code", code).addValue("heard", words)
                        .addValue("now", Timestamp.from(now))) == 1;
    }
}

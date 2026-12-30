package com.flowcortex.film.infrastructure;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Counts the questions a member asks the film assistant and what the answers cost, by day. It holds no word. */
@Repository
public class AssistantUsageStore {

    private final NamedParameterJdbcTemplate jdbc;

    AssistantUsageStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Counts one more question of that day; false, and nothing counted, when {@code perDay} were asked already. */
    public boolean count(UUID ownerId, LocalDate day, int perDay) {
        return jdbc.update("""
                INSERT INTO film_assistant_usage AS u (owner_id, day, asks) VALUES (:owner, :day, 1)
                ON CONFLICT (owner_id, day) DO UPDATE SET asks = u.asks + 1 WHERE u.asks < :limit""",
                of(ownerId, day).addValue("limit", perDay)) == 1;
    }

    /** Adds what an answer cost to the day its question was counted on. */
    public void answered(UUID ownerId, LocalDate day, int inputTokens, int outputTokens, BigDecimal credits) {
        jdbc.update("""
                UPDATE film_assistant_usage SET input_tokens = input_tokens + :input,
                    output_tokens = output_tokens + :output, credits = credits + :credits
                WHERE owner_id = :owner AND day = :day""",
                of(ownerId, day).addValue("input", inputTokens).addValue("output", outputTokens)
                        .addValue("credits", credits));
    }

    private static MapSqlParameterSource of(UUID ownerId, LocalDate day) {
        return new MapSqlParameterSource("owner", ownerId).addValue("day", day);
    }
}

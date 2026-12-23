package com.flowcortex.chat.turn;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Sums {@code chat_turn_usage} over whole days in Vietnam time, by day, by model and by member. */
@Component("chatTurnUsageReport")
public class TurnUsageReport {

    public static final ZoneId DAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final String TALLY = "count(*) AS turns, "
            + "count(*) FILTER (WHERE usage_state = 'partial') AS partial_turns, "
            + "count(*) FILTER (WHERE usage_state = 'unknown') AS unknown_turns, "
            + "count(*) FILTER (WHERE usage_state <> 'unknown' AND cost_credits IS NULL) AS unpriced_turns, "
            + "sum(input_tokens) AS input_tokens, sum(output_tokens) AS output_tokens, "
            + "sum(cost_credits) AS cost_credits FROM chat_turn_usage WHERE created_at >= ? AND created_at < ?";

    private static final String COSTLIEST_FIRST = " ORDER BY cost_credits DESC NULLS LAST, turns DESC, ";

    private final JdbcTemplate jdbcTemplate;

    TurnUsageReport(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** The days from {@code from} to {@code to}, both included. */
    public record Days(LocalDate from, LocalDate to) {

        private Timestamp start() {
            return startOf(from);
        }

        private Timestamp end() {
            return startOf(to.plusDays(1));
        }

        private static Timestamp startOf(LocalDate day) {
            Instant instant = day.atStartOfDay(DAY_ZONE).toInstant();
            return Timestamp.from(instant);
        }
    }

    /**
     * What a group of turns used. {@code partialTurns} count with the tokens seen, a lower bound;
     * {@code unknownTurns} have no count and {@code unpricedTurns} a count but no price, so neither adds to the
     * cost. A sum is null, never zero, when no turn of the group has a value for it.
     */
    @Schema(name = "ChatUsageTally")
    public record Tally(
            @Schema(requiredMode = RequiredMode.REQUIRED) long turns,
            @Schema(requiredMode = RequiredMode.REQUIRED) long partialTurns,
            @Schema(requiredMode = RequiredMode.REQUIRED) long unknownTurns,
            @Schema(requiredMode = RequiredMode.REQUIRED) long unpricedTurns,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Long inputTokens,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Long outputTokens,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) BigDecimal costCredits) {
    }

    @Schema(name = "ChatUsageDay")
    public record DayUsage(
            @Schema(requiredMode = RequiredMode.REQUIRED) LocalDate day,
            @Schema(requiredMode = RequiredMode.REQUIRED) Tally usage) {
    }

    /** {@code modelKey} is null for the turns whose model was never recorded. */
    @Schema(name = "ChatUsageModel")
    public record ModelUsage(
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String modelKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) Tally usage) {
    }

    public record MemberUsage(UUID memberId, Tally usage) {
    }

    public Tally total(Days days) {
        return jdbcTemplate.queryForObject("SELECT " + TALLY, (rs, rowNum) -> tally(rs), days.start(), days.end());
    }

    /** The days that have turns, latest first. */
    public List<DayUsage> byDay(Days days) {
        return jdbcTemplate.query("SELECT (created_at AT TIME ZONE '" + DAY_ZONE + "')::date AS day, " + TALLY
                        + " GROUP BY day ORDER BY day DESC",
                (rs, rowNum) -> new DayUsage(rs.getObject("day", LocalDate.class), tally(rs)),
                days.start(), days.end());
    }

    public List<ModelUsage> byModel(Days days) {
        return jdbcTemplate.query("SELECT model_key, " + TALLY + " GROUP BY model_key" + COSTLIEST_FIRST + "model_key",
                (rs, rowNum) -> new ModelUsage(rs.getString("model_key"), tally(rs)), days.start(), days.end());
    }

    public List<MemberUsage> byMember(Days days, int limit, long offset) {
        return jdbcTemplate.query("SELECT member_id, " + TALLY + " GROUP BY member_id" + COSTLIEST_FIRST
                        + "member_id LIMIT ? OFFSET ?",
                (rs, rowNum) -> new MemberUsage(rs.getObject("member_id", UUID.class), tally(rs)),
                days.start(), days.end(), limit, offset);
    }

    public long members(Days days) {
        return jdbcTemplate.queryForObject("SELECT count(DISTINCT member_id) FROM chat_turn_usage "
                + "WHERE created_at >= ? AND created_at < ?", Long.class, days.start(), days.end());
    }

    private static Tally tally(ResultSet rs) throws SQLException {
        return new Tally(rs.getLong("turns"), rs.getLong("partial_turns"), rs.getLong("unknown_turns"),
                rs.getLong("unpriced_turns"), sum(rs, "input_tokens"), sum(rs, "output_tokens"),
                rs.getBigDecimal("cost_credits"));
    }

    private static Long sum(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.longValueExact();
    }
}

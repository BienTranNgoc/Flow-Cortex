package com.flowcortex.credit.infrastructure;

import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.user.api.ActivityCursor;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** One member's ledger entries, newest first, read on {@code idx_credit_ledger_user_created_at}. */
@Repository
public class CreditLedgerReader {

    public static final String CURSOR_SOURCE = "credit_ledger";

    private final NamedParameterJdbcTemplate jdbc;

    CreditLedgerReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Every filter but {@code userId} is optional (null); {@code from} is inclusive and {@code to} exclusive. A
     * charge outside workflows (a CV check) carries one id as both run and step, so it is listed with no run.
     */
    public List<LedgerLine> page(UUID userId, LedgerEntryType type, Instant from, Instant to, ActivityCursor after,
            int limit) {
        ActivityCursor.Bound bound = ActivityCursor.boundFor(after, CURSOR_SOURCE);
        MapSqlParameterSource params = new MapSqlParameterSource(bound.params())
                .addValue("userId", userId)
                .addValue("limit", limit);
        StringBuilder where = new StringBuilder("l.user_id = :userId");
        if (type != null) {
            where.append(" AND l.kind IN (:kinds)");
            params.addValue("kinds", type.kinds());
        }
        if (from != null) {
            where.append(" AND l.created_at >= :from");
            params.addValue("from", Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND l.created_at < :to");
            params.addValue("to", Timestamp.from(to));
        }
        where.append(bound.clause("l.created_at", "l.id"));
        return jdbc.query("SELECT l.id, l.kind, l.amount, l.created_at, "
                + "CASE WHEN l.run_id IS DISTINCT FROM l.run_step_id THEN l.run_id END AS run_id, "
                + "a.reason, a.actor_id FROM credit_ledger l LEFT JOIN credit_adjustment a ON a.id = l.id WHERE "
                + where + " ORDER BY l.created_at DESC, l.id DESC LIMIT :limit", params, (rs, row) -> {
                    LedgerEntryType entryType = LedgerEntryType.ofKind(rs.getString("kind"));
                    return new LedgerLine(rs.getObject("id", UUID.class), entryType,
                            entryType.signed(rs.getLong("amount")), rs.getObject("run_id", UUID.class),
                            rs.getTimestamp("created_at").toInstant(), rs.getString("reason"),
                            rs.getObject("actor_id", UUID.class));
                });
    }
}

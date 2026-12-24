package com.flowcortex.billing.plan;

import com.flowcortex.billing.api.StartedPlans;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The paid plan periods of members. A period paid ahead has its start in the future. */
@Repository
public class PlanPeriodRepository implements StartedPlans {

    private static final String PERIOD_COLUMNS = """
            SELECT p.id, p.tier_id, p.payment_id, p.started_at, p.ends_at, p.created_at, t.name, t.name_en, t.sort_order
            FROM member_plan_period p JOIN pricing_tier t ON t.id = p.tier_id
            WHERE p.user_id = :user AND p.ended_early_at IS NULL
            """;

    private static final String PERIOD = PERIOD_COLUMNS + " AND p.ends_at > :now";

    private static final String UNCREDITED = """
            SELECT p.payment_id, p.user_id, t.credits, p.previous_payment_id, p.started_at > p.created_at AS ahead
            FROM member_plan_period p JOIN payment_transaction t ON t.id = p.payment_id
            WHERE p.credited_at IS NULL
            """;

    private final NamedParameterJdbcTemplate jdbc;

    PlanPeriodRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A period with its tier; {@code position} orders tiers from the lowest, and {@code boughtAhead} says it was
     * paid before it started.
     */
    public record Period(UUID id, String tierId, String name, String nameEn, int position, UUID paymentId,
            Instant startedAt, Instant endsAt, boolean boughtAhead) {
    }

    /**
     * What became of a plan order: the tier it buys, the start of its period when that was bought ahead,
     * the end of its period (null when it has none) and whether it waits for a person.
     */
    public record PlanOrderFacts(String name, String nameEn, Instant startsAt, Instant endsAt, boolean held) {
    }

    /** The period that has started and not ended. */
    public Optional<Period> running(UUID user, Instant now) {
        return periods(PERIOD + " AND p.started_at <= :now ORDER BY p.started_at DESC LIMIT 1", user, now).stream()
                .findFirst();
    }

    /**
     * The running period and the next one waiting for it, in that order; either may be missing, and a lone one is
     * the running one. It does not ask when they start: the next one begins exactly where the running one ends,
     * and another instance's clock may be a little ahead.
     */
    public List<Period> unended(UUID user, Instant now) {
        return periods(PERIOD + " ORDER BY p.started_at, p.created_at", user, now);
    }

    /** The newest period that ran to its end, not one an upgrade ended early. */
    public Optional<Period> ended(UUID user, Instant now) {
        return periods(PERIOD_COLUMNS + " AND p.ends_at <= :now ORDER BY p.ends_at DESC, p.started_at DESC LIMIT 1",
                user, now).stream().findFirst();
    }

    public PlanOrderFacts orderPlan(UUID paymentId, String tierId) {
        return jdbc.queryForObject("""
                SELECT t.name, t.name_en, CASE WHEN p.started_at > p.created_at THEN p.started_at END AS started_at,
                    COALESCE(p.ended_early_at, p.ends_at) AS ends_at,
                    EXISTS (SELECT 1 FROM payment_review r
                        WHERE r.transaction_id = :payment AND r.reason = 'plan_not_applicable') AS held
                FROM pricing_tier t LEFT JOIN member_plan_period p ON p.payment_id = :payment
                WHERE t.id = :tier
                """, new MapSqlParameterSource("payment", paymentId).addValue("tier", tierId),
                (rs, row) -> new PlanOrderFacts(rs.getString("name"), rs.getString("name_en"),
                        instant(rs, "started_at"), instant(rs, "ends_at"), rs.getBoolean("held")));
    }

    /** Held until the surrounding transaction ends: one payment or time skip of a member is applied at a time. */
    void lockMember(UUID user) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('plan:' || :user, 0))",
                new MapSqlParameterSource("user", user.toString()));
    }

    boolean isSimulatedOrder(UUID paymentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM payment_transaction "
                + "WHERE id = :id AND provider = 'vietqr' AND kind = 'plan_purchase')",
                new MapSqlParameterSource("id", paymentId), Boolean.class));
    }

    boolean startedBy(UUID paymentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM member_plan_period WHERE payment_id = :id)",
                new MapSqlParameterSource("id", paymentId), Boolean.class));
    }

    /** The tier's place in the order of tiers, also for a tier no longer on sale. */
    public int position(String tierId) {
        return jdbc.queryForObject("SELECT sort_order FROM pricing_tier WHERE id = :tier",
                new MapSqlParameterSource("tier", tierId), Integer.class);
    }

    /** {@code createdAt} is the payment's time, before {@code startedAt} for a period bought ahead. */
    void insert(UUID user, String tierId, UUID paymentId, UUID previousPaymentId, Instant startedAt,
            Instant endsAt, Instant createdAt) {
        jdbc.update("""
                INSERT INTO member_plan_period (id, user_id, tier_id, payment_id, previous_payment_id, started_at,
                    ends_at, created_at)
                VALUES (:id, :user, :tier, :payment, :previous, :startedAt, :endsAt, :createdAt)
                """,
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("user", user).addValue("tier", tierId)
                        .addValue("payment", paymentId).addValue("previous", previousPaymentId, Types.OTHER)
                        .addValue("startedAt", Timestamp.from(startedAt))
                        .addValue("endsAt", Timestamp.from(endsAt))
                        .addValue("createdAt", Timestamp.from(createdAt)));
    }

    void move(UUID periodId, Instant startedAt, Instant endsAt) {
        jdbc.update("UPDATE member_plan_period SET started_at = :startedAt, ends_at = :endsAt WHERE id = :id",
                new MapSqlParameterSource("id", periodId).addValue("startedAt", Timestamp.from(startedAt))
                        .addValue("endsAt", Timestamp.from(endsAt)));
    }

    @Override
    public List<StartedPlan> uncredited(Instant now, Instant announcedBefore, int limit) {
        return jdbc.query(UNCREDITED + " AND (p.started_at <= :announcedBefore "
                + "OR (p.started_at > p.created_at AND p.started_at <= :now)) "
                + "ORDER BY p.started_at, p.id LIMIT :limit",
                new MapSqlParameterSource("now", Timestamp.from(now))
                        .addValue("announcedBefore", Timestamp.from(announcedBefore)).addValue("limit", limit),
                startedPlan());
    }

    @Override
    public List<StartedPlan> uncreditedOf(UUID userId, Instant now) {
        return jdbc.query(UNCREDITED + " AND p.user_id = :user AND p.started_at <= :now ORDER BY p.started_at, p.id",
                new MapSqlParameterSource("user", userId).addValue("now", Timestamp.from(now)), startedPlan());
    }

    @Override
    public void markCredited(UUID paymentId, Instant now) {
        jdbc.update("UPDATE member_plan_period SET credited_at = :now "
                + "WHERE payment_id = :payment AND credited_at IS NULL",
                new MapSqlParameterSource("payment", paymentId).addValue("now", Timestamp.from(now)));
    }

    @Override
    public Set<UUID> withoutPlan(Collection<UUID> userIds, Instant now) {
        Set<UUID> without = new HashSet<>(userIds);
        if (!without.isEmpty()) {
            jdbc.queryForList("SELECT DISTINCT user_id FROM member_plan_period "
                    + "WHERE user_id IN (:users) AND ended_early_at IS NULL AND ends_at > :now",
                    new MapSqlParameterSource("users", userIds).addValue("now", Timestamp.from(now)), UUID.class)
                    .forEach(without::remove);
        }
        return without;
    }

    @Override
    public Optional<UUID> newestEndedPeriod(UUID userId, Instant now) {
        return ended(userId, now).map(Period::id);
    }

    void endEarly(UUID periodId, Instant now) {
        jdbc.update("UPDATE member_plan_period SET ended_early_at = :now WHERE id = :id",
                new MapSqlParameterSource("id", periodId).addValue("now", Timestamp.from(now)));
    }

    private List<Period> periods(String sql, UUID user, Instant now) {
        return jdbc.query(sql, new MapSqlParameterSource("user", user).addValue("now", Timestamp.from(now)),
                (rs, row) -> new Period(rs.getObject("id", UUID.class), rs.getString("tier_id"),
                        rs.getString("name"), rs.getString("name_en"), rs.getInt("sort_order"),
                        rs.getObject("payment_id", UUID.class), instant(rs, "started_at"), instant(rs, "ends_at"),
                        instant(rs, "started_at").isAfter(instant(rs, "created_at"))));
    }

    private static RowMapper<StartedPlan> startedPlan() {
        return (rs, row) -> new StartedPlan(rs.getObject("payment_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getLong("credits"),
                rs.getObject("previous_payment_id", UUID.class), rs.getBoolean("ahead"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}

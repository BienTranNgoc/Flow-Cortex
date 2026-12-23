package com.flowcortex.billing.plan;

import com.flowcortex.billing.api.StartedPlans;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The paid plan periods of members. */
@Repository
public class PlanPeriodRepository implements StartedPlans {

    private static final String PERIOD = """
            SELECT p.id, p.tier_id, p.payment_id, p.started_at, p.ends_at, t.name, t.name_en, t.sort_order
            FROM member_plan_period p JOIN pricing_tier t ON t.id = p.tier_id
            WHERE p.user_id = :user AND p.ended_early_at IS NULL AND p.ends_at > :now
            """;

    private final NamedParameterJdbcTemplate jdbc;

    PlanPeriodRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A period with its tier; {@code position} orders tiers from the lowest. */
    public record Period(UUID id, String tierId, String name, String nameEn, int position, UUID paymentId,
            Instant startedAt, Instant endsAt) {
    }

    /**
     * What became of a plan order: the tier it buys, the end of the period it started (null when it started
     * none) and whether it waits for a person.
     */
    public record PlanOrderFacts(String name, String nameEn, Instant endsAt, boolean held) {
    }

    /** The period that has started and not ended. */
    public Optional<Period> running(UUID user, Instant now) {
        return period(PERIOD + " AND p.started_at <= :now ORDER BY p.started_at DESC LIMIT 1", user, now);
    }

    /**
     * The period a payment settling now meets. It does not ask when it started: no period starts in the future,
     * and another instance's clock may be a little ahead.
     */
    Optional<Period> unended(UUID user, Instant now) {
        return period(PERIOD + " ORDER BY p.started_at DESC LIMIT 1", user, now);
    }

    public PlanOrderFacts orderPlan(UUID paymentId, String tierId) {
        return jdbc.queryForObject("""
                SELECT t.name, t.name_en, COALESCE(p.ended_early_at, p.ends_at) AS ends_at,
                    EXISTS (SELECT 1 FROM payment_review r
                        WHERE r.transaction_id = :payment AND r.reason = 'plan_not_applicable') AS held
                FROM pricing_tier t LEFT JOIN member_plan_period p ON p.payment_id = :payment
                WHERE t.id = :tier
                """, new MapSqlParameterSource("payment", paymentId).addValue("tier", tierId),
                (rs, row) -> new PlanOrderFacts(rs.getString("name"), rs.getString("name_en"), instant(rs, "ends_at"),
                        rs.getBoolean("held")));
    }

    /** One paid plan order of a member is decided at a time; held until the surrounding transaction ends. */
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

    void insert(UUID user, String tierId, UUID paymentId, UUID previousPaymentId, Instant startedAt,
            Instant endsAt) {
        jdbc.update("""
                INSERT INTO member_plan_period (id, user_id, tier_id, payment_id, previous_payment_id, started_at,
                    ends_at, created_at)
                VALUES (:id, :user, :tier, :payment, :previous, :startedAt, :endsAt, :startedAt)
                """,
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("user", user).addValue("tier", tierId)
                        .addValue("payment", paymentId).addValue("previous", previousPaymentId, Types.OTHER)
                        .addValue("startedAt", Timestamp.from(startedAt))
                        .addValue("endsAt", Timestamp.from(endsAt)));
    }

    @Override
    public List<StartedPlan> uncredited(Instant startedBefore, int limit) {
        return jdbc.query("""
                SELECT p.payment_id, p.user_id, t.credits, p.previous_payment_id
                FROM member_plan_period p JOIN payment_transaction t ON t.id = p.payment_id
                WHERE p.credited_at IS NULL AND p.started_at <= :startedBefore
                ORDER BY p.started_at, p.id LIMIT :limit
                """,
                new MapSqlParameterSource("startedBefore", Timestamp.from(startedBefore)).addValue("limit", limit),
                (rs, row) -> new StartedPlan(rs.getObject("payment_id", UUID.class),
                        rs.getObject("user_id", UUID.class), rs.getLong("credits"),
                        rs.getObject("previous_payment_id", UUID.class)));
    }

    @Override
    public void markCredited(UUID paymentId, Instant now) {
        jdbc.update("UPDATE member_plan_period SET credited_at = :now "
                + "WHERE payment_id = :payment AND credited_at IS NULL",
                new MapSqlParameterSource("payment", paymentId).addValue("now", Timestamp.from(now)));
    }

    void endEarly(UUID periodId, Instant now) {
        jdbc.update("UPDATE member_plan_period SET ended_early_at = :now WHERE id = :id",
                new MapSqlParameterSource("id", periodId).addValue("now", Timestamp.from(now)));
    }

    private Optional<Period> period(String sql, UUID user, Instant now) {
        return jdbc.query(sql, new MapSqlParameterSource("user", user).addValue("now", Timestamp.from(now)),
                (rs, row) -> new Period(rs.getObject("id", UUID.class), rs.getString("tier_id"),
                        rs.getString("name"), rs.getString("name_en"), rs.getInt("sort_order"),
                        rs.getObject("payment_id", UUID.class), instant(rs, "started_at"), instant(rs, "ends_at")))
                .stream().findFirst();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}

package com.flowcortex.credit.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.user.api.ActivityCursor;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Real Postgres verification of {@link CreditLedgerReader} filters, cursors, CV-check run hiding and adjustment joins. */
class CreditLedgerReaderIT {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    private static NamedParameterJdbcTemplate jdbc;
    private static CreditLedgerReader reader;

    static {
        POSTGRES.start();
    }

    @BeforeAll
    static void migrateSchema() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        String migrationsDir = System.getProperty("flowcortex.migrations.dir");
        Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(dataSource)
                .locations("filesystem:" + migrationsDir)
                .load()
                .migrate();
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        reader = new CreditLedgerReader(jdbc);
    }

    private static UUID insertLedger(UUID userId, String kind, long amount, UUID runId, UUID runStepId,
            String sourceKind, UUID sourceId, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO credit_ledger (id, user_id, run_id, run_step_id, attempt, kind, amount,"
                + " source_kind, source_id, created_at) VALUES (:id, :userId, :runId, :runStepId, 1, :kind, :amount,"
                + " :sourceKind, :sourceId, :createdAt)",
                new MapSqlParameterSource("id", id)
                        .addValue("userId", userId)
                        .addValue("runId", runId, Types.OTHER)
                        .addValue("runStepId", runStepId, Types.OTHER)
                        .addValue("kind", kind)
                        .addValue("amount", amount)
                        .addValue("sourceKind", sourceKind, Types.VARCHAR)
                        .addValue("sourceId", sourceId, Types.OTHER)
                        .addValue("createdAt", Timestamp.from(createdAt)));
        return id;
    }

    private static void insertAdjustment(UUID ledgerId, UUID userId, UUID actorId, long amount, String reason,
            Instant createdAt) {
        jdbc.update("INSERT INTO credit_adjustment (id, user_id, actor_id, amount, reason, idempotency_key, created_at)"
                + " VALUES (:id, :userId, :actorId, :amount, :reason, :key, :createdAt)",
                new MapSqlParameterSource("id", ledgerId)
                        .addValue("userId", userId)
                        .addValue("actorId", actorId)
                        .addValue("amount", amount)
                        .addValue("reason", reason)
                        .addValue("key", UUID.randomUUID())
                        .addValue("createdAt", Timestamp.from(createdAt)));
    }

    @Test
    void pagesLedgerWithTypeTimeBoundsCursorRunMaskingAndAdjustmentMetadata() {
        UUID userId = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID workflowRunId = UUID.randomUUID();
        UUID workflowStepId = UUID.randomUUID();
        UUID cvCheckId = UUID.randomUUID();

        Instant t1 = Instant.parse("2026-12-20T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-21T10:00:00Z");
        Instant t3 = Instant.parse("2026-12-22T10:00:00Z");
        Instant t4 = Instant.parse("2026-12-23T10:00:00Z");
        Instant t5 = Instant.parse("2026-12-24T10:00:00Z");

        UUID grantId = insertLedger(userId, "grant", 500L, null, null, null, null, t1);
        UUID wfChargeId = insertLedger(userId, "debit", 30L, workflowRunId, workflowStepId, null, null, t2);
        UUID cvChargeId = insertLedger(userId, "debit", 15L, cvCheckId, cvCheckId, null, null, t3);
        UUID adjId = insertLedger(userId, "adjustment", -20L, null, null, null, null, t4);
        insertAdjustment(adjId, userId, actorId, -20L, "Manual correction", t4);
        UUID topupId = insertLedger(userId, "topup", 100L, null, null, "payment", UUID.randomUUID(), t5);
        insertLedger(otherUser, "grant", 999L, null, null, null, null, t5);

        List<LedgerLine> all = reader.page(userId, null, null, null, null, 10);
        assertThat(all).extracting(LedgerLine::id)
                .containsExactly(topupId, adjId, cvChargeId, wfChargeId, grantId);

        assertThat(all.get(0)).isEqualTo(new LedgerLine(topupId, LedgerEntryType.PURCHASE, 100L, null, t5, null, null));
        assertThat(all.get(1)).isEqualTo(new LedgerLine(adjId, LedgerEntryType.ADJUSTMENT, -20L, null, t4,
                "Manual correction", actorId));
        assertThat(all.get(2)).isEqualTo(new LedgerLine(cvChargeId, LedgerEntryType.CHARGE, -15L, null, t3, null, null));
        assertThat(all.get(3)).isEqualTo(
                new LedgerLine(wfChargeId, LedgerEntryType.CHARGE, -30L, workflowRunId, t2, null, null));
        assertThat(all.get(4)).isEqualTo(new LedgerLine(grantId, LedgerEntryType.GIFT, 500L, null, t1, null, null));

        List<LedgerLine> charges = reader.page(userId, LedgerEntryType.CHARGE, null, null, null, 10);
        assertThat(charges).extracting(LedgerLine::id).containsExactly(cvChargeId, wfChargeId);

        List<LedgerLine> window = reader.page(userId, null, t2, t5, null, 10);
        assertThat(window).extracting(LedgerLine::id).containsExactly(adjId, cvChargeId, wfChargeId);

        List<LedgerLine> firstPage = reader.page(userId, null, null, null, null, 2);
        assertThat(firstPage).extracting(LedgerLine::id).containsExactly(topupId, adjId);

        LedgerLine last = firstPage.getLast();
        ActivityCursor cursor = new ActivityCursor(last.createdAt(), CreditLedgerReader.CURSOR_SOURCE, last.id());
        List<LedgerLine> secondPage = reader.page(userId, null, null, null, cursor, 2);
        assertThat(secondPage).extracting(LedgerLine::id).containsExactly(cvChargeId, wfChargeId);
    }
}

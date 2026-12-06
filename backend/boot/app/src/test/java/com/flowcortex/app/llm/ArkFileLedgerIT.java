package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.llm.ark.ArkFileLedger;
import com.flowcortex.llm.ark.ArkFileLedger.Entry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The Ark file cleanup ledger against the real migration: one row per file, oldest first. */
class ArkFileLedgerIT extends AbstractPostgresBootTest {

    private static final Instant EXPIRY = Instant.parse("2026-11-28T10:00:00Z");

    private ArkFileLedger ledger;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void emptyTheTable() throws SQLException {
        try (Connection connection = plainConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DELETE FROM llm_ark_file_cleanup");
        }
        ledger = new ArkFileLedger(new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())));
    }

    private static Connection plainConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void ageRow(String fileId, long hours) throws SQLException {
        try (Connection connection = plainConnection(); Statement statement = connection.createStatement()) {
            statement.execute("UPDATE llm_ark_file_cleanup SET created_at = now() - interval '" + hours
                    + " hours' WHERE file_id = '" + fileId + "'");
        }
    }

    @Test
    void recordingTheSameFileTwiceKeepsOneRow() throws SQLException {
        ledger.record("f1", EXPIRY);
        ledger.record("f1", EXPIRY.plusSeconds(60));

        try (Connection connection = plainConnection(); Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT count(*) FROM llm_ark_file_cleanup")) {
            rows.next();
            assertThat(rows.getInt(1)).isEqualTo(1);
        }
        assertThat(ledger.oldest(10)).containsExactly(new Entry("f1", EXPIRY));
    }

    @Test
    void oldestReturnsRowsByCreatedAt() throws SQLException {
        ledger.record("newest", EXPIRY);
        ledger.record("oldest", EXPIRY.plus(1, ChronoUnit.HOURS));
        ledger.record("middle", EXPIRY.plus(2, ChronoUnit.HOURS));
        ageRow("oldest", 3);
        ageRow("middle", 2);

        List<Entry> two = ledger.oldest(2);

        assertThat(two).extracting(Entry::fileId).containsExactly("oldest", "middle");
        assertThat(two.get(0).expireAt()).isEqualTo(EXPIRY.plus(1, ChronoUnit.HOURS));

        ledger.remove("oldest");

        assertThat(ledger.oldest(10)).extracting(Entry::fileId).containsExactly("middle", "newest");
    }
}

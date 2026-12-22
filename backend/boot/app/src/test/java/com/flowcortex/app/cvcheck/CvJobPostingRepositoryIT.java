package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository.StalePosting;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The job posting upsert against the real unique key (a posting is unique per source, external id and role), and
 * the model tag a stored vector carries: written with the vector, kept with it, found stale when it differs, and
 * set on existing vectors by migration {@code V2026.12.22.200}.
 */
@Testcontainers
@SpringBootTest
class CvJobPostingRepositoryIT extends AbstractPostgresBootTest {

    private static final String MIGRATION = "db/migration/V2026.12.22.200__cv_job_postings_embedding_model.sql";
    private static final String SYNC_JOB = "cvcheck.job-feed-sync";
    private static final String CURRENT = "ollama/bge-m3";

    @Autowired
    private CvJobPostingRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private final String source = "it-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void removeWhatTheTestAdded() {
        jdbc.update("DELETE FROM cv_job_postings WHERE source = ?", source);
    }

    private JobPosting posting(String title) {
        return posting("ext-1", title);
    }

    private JobPosting posting(String externalId, String title) {
        return new JobPosting(source, externalId, title, "Acme", "Remote", "", "", List.of(), "",
                "https://x.test/" + externalId, null);
    }

    private Map<String, Object> row(String externalId) {
        return jdbc.queryForMap("SELECT embedding::text AS vector, embedding_model AS model "
                + "FROM cv_job_postings WHERE source = ? AND external_id = ?", source, externalId);
    }

    private void runMigration() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(MIGRATION));
        }
    }

    private Timestamp scheduledRunOrNull() {
        return jdbc.query("SELECT next_run_at FROM scheduled_job WHERE name = ?", (rs, n) -> rs.getTimestamp(1),
                SYNC_JOB).stream().findFirst().orElse(null);
    }

    @Test
    void theSamePostingForTwoRolesKeepsOneRowPerRoleAndAResyncUpdatesInPlace() {
        Instant now = Instant.now();
        repository.upsertForRole("backend", List.of(posting("Backend dev")), now);
        repository.upsertForRole("frontend", List.of(posting("Frontend dev")), now);
        repository.upsertForRole("backend", List.of(posting("Backend dev v2")), now);

        assertThat(repository.findFreshByRoleKey("backend", now.minusSeconds(60), 10))
                .extracting(JobPosting::title).containsExactly("Backend dev v2");
        assertThat(repository.findFreshByRoleKey("frontend", now.minusSeconds(60), 10))
                .extracting(JobPosting::title).containsExactly("Frontend dev");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cv_job_postings WHERE source = ?", Integer.class, source))
                .isEqualTo(2);
    }

    @Test
    void anUpsertWithAVectorWritesTheVectorAndItsModelAndReadsBackWithBoth() {
        Instant now = Instant.now();
        repository.upsertForRole("backend", List.of(posting("Backend dev").withEmbedding(new float[] {0.5f, 0.25f},
                "gemini-embedding-001")), now);
        repository.upsertForRole("backend", List.of(posting("Backend dev").withEmbedding(new float[] {1f, 0f},
                CURRENT)), now);

        assertThat(row("ext-1")).containsEntry("vector", "{1,0}").containsEntry("model", CURRENT);
        JobPosting read = repository.findFreshByRoleKey("backend", now.minusSeconds(60), 10).getFirst();
        assertThat(read.embedding()).containsExactly(1f, 0f);
        assertThat(read.embeddingModel()).isEqualTo(CURRENT);
    }

    @Test
    void anUpsertWithoutAVectorKeepsTheOldVectorAndItsModel() {
        Instant now = Instant.now();
        repository.upsertForRole("backend", List.of(posting("Backend dev").withEmbedding(new float[] {0.5f, 0.25f},
                CURRENT)), now);
        repository.upsertForRole("backend", List.of(posting("Backend dev v2")), now);

        assertThat(row("ext-1")).containsEntry("vector", "{0.5,0.25}").containsEntry("model", CURRENT);
        assertThat(repository.findFreshByRoleKey("backend", now.minusSeconds(60), 10))
                .extracting(JobPosting::title).containsExactly("Backend dev v2");
    }

    @Test
    void findStaleReturnsRowsWithoutAVectorOrWithAnotherModelOrNoModelOldestFirstUpToTheLimit() {
        Instant now = Instant.now();
        repository.upsertForRole("r", List.of(posting("current", "Current").withEmbedding(new float[] {1f}, CURRENT)),
                now.minusSeconds(500));
        repository.upsertForRole("r", List.of(posting("other", "Other").withEmbedding(new float[] {1f},
                "gemini-embedding-001")), now.minusSeconds(300));
        repository.upsertForRole("r", List.of(posting("none", "None")), now.minusSeconds(400));
        repository.upsertForRole("r", List.of(posting("untagged", "Untagged")), now.minusSeconds(200));
        jdbc.update("UPDATE cv_job_postings SET embedding = '{1}'::real[] WHERE source = ? AND external_id = ?",
                source, "untagged");

        List<StalePosting> stale = repository.findStale(CURRENT, 1000).stream()
                .filter(s -> s.posting().source().equals(source)).toList();

        assertThat(stale).extracting(s -> s.posting().externalId()).containsExactly("none", "other", "untagged");
        assertThat(repository.findStale(CURRENT, 1)).hasSize(1);
        assertThat(stale.getFirst().posting().embedding()).isNull();
        assertThat(stale.get(1).posting().embeddingModel()).isEqualTo("gemini-embedding-001");
    }

    @Test
    void updateEmbeddingWritesTheVectorAndTheModelTogetherAndTheRowIsNoLongerStale() {
        Instant now = Instant.now();
        repository.upsertForRole("r", List.of(posting("old", "Old").withEmbedding(new float[] {1f},
                "gemini-embedding-001")), now);
        StalePosting stale = repository.findStale(CURRENT, 1000).stream()
                .filter(s -> s.posting().source().equals(source)).findFirst().orElseThrow();

        assertThat(repository.updateEmbedding(stale.id(), new float[] {0.6f, 0.8f}, CURRENT)).isEqualTo(1);

        assertThat(row("old")).containsEntry("vector", "{0.6,0.8}").containsEntry("model", CURRENT);
        assertThat(repository.findStale(CURRENT, 1000)).noneMatch(s -> s.posting().source().equals(source));
    }

    @Test
    void theMigrationTagsOnlyExistingVectorsChangesNoVectorAndMakesTheSyncDue() throws SQLException {
        Timestamp original = scheduledRunOrNull();
        try {
            jdbc.update("INSERT INTO cv_job_postings (source, external_id, title, company, location, apply_url, "
                    + "embedding) VALUES (?, 'with-vector', 't', 'c', 'l', 'u', '{0.1,0.2}'::real[])", source);
            jdbc.update("INSERT INTO cv_job_postings (source, external_id, title, company, location, apply_url) "
                    + "VALUES (?, 'no-vector', 't', 'c', 'l', 'u')", source);
            jdbc.update("INSERT INTO scheduled_job (name, interval_ms, next_run_at, created_at, updated_at) "
                    + "VALUES (?, 604800000, now() + interval '7 days', now(), now()) ON CONFLICT (name) DO UPDATE "
                    + "SET next_run_at = now() + interval '7 days'", SYNC_JOB);

            runMigration();

            assertThat(row("with-vector")).containsEntry("vector", "{0.1,0.2}")
                    .containsEntry("model", "gemini-embedding-001");
            assertThat(row("no-vector")).containsEntry("model", null).containsEntry("vector", null);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cv_job_postings WHERE source = ?", Integer.class,
                    source)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT next_run_at <= now() FROM scheduled_job WHERE name = ?",
                    Boolean.class, SYNC_JOB)).isTrue();
        } finally {
            if (original == null) {
                jdbc.update("DELETE FROM scheduled_job WHERE name = ?", SYNC_JOB);
            } else {
                jdbc.update("UPDATE scheduled_job SET next_run_at = ? WHERE name = ?", original, SYNC_JOB);
            }
        }
    }

    @Test
    void theMigrationIsANoOpForTheScheduleWhenTheSyncJobHasNoRowYet() throws SQLException {
        Timestamp original = scheduledRunOrNull();
        jdbc.update("DELETE FROM scheduled_job WHERE name = ?", SYNC_JOB);
        try {
            runMigration();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM scheduled_job WHERE name = ?", Integer.class,
                    SYNC_JOB)).isZero();
        } finally {
            if (original != null) {
                jdbc.update("INSERT INTO scheduled_job (name, interval_ms, next_run_at, created_at, updated_at) "
                        + "VALUES (?, 604800000, ?, now(), now()) ON CONFLICT (name) DO NOTHING", SYNC_JOB, original);
            }
        }
    }

    @Test
    void countEmbeddedCountsOnlyVectorsOfTheGivenModel() {
        long before = repository.countEmbedded(CURRENT);

        repository.upsertForRole("count", List.of(
                posting("c-1", "A").withEmbedding(new float[]{1f}, CURRENT),
                posting("c-2", "B").withEmbedding(new float[]{1f}, CURRENT),
                posting("c-3", "C").withEmbedding(new float[]{1f}, "gemini-embedding-001"),
                posting("c-4", "D")), Instant.now());

        assertThat(repository.countEmbedded(CURRENT)).isEqualTo(before + 2);
    }
}

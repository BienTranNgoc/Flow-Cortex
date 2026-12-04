package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The job posting upsert against the real unique key: a posting is unique per (source, external id, role). */
@Testcontainers
@SpringBootTest
class CvJobPostingRepositoryIT extends AbstractPostgresBootTest {

    @Autowired
    private CvJobPostingRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    private final String source = "it-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void removeWhatTheTestAdded() {
        jdbc.update("DELETE FROM cv_job_postings WHERE source = ?", source);
    }

    private JobPosting posting(String title) {
        return new JobPosting(source, "ext-1", title, "Acme", "Remote", "", "", List.of(), "", "https://x.test/1", null);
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
}

package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.user.api.UserView;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "flowcortex.workflow.reaper-interval-ms=3600000")
@AutoConfigureTestRestTemplate
class CvCheckEndpointsIT extends AbstractWorkflowHttpIT {

    private static final String SAMPLE_CV = """
            Nguyen Van A
            Senior Backend Engineer | Ho Chi Minh City, Vietnam
            Email: nguyenvana@example.com | Phone: +84 912 345 678

            EXPERIENCE
            Backend Engineer - Acme Tech (2022 - Present)
            - Built Spring Boot microservices serving 50,000 daily active users with PostgreSQL and Redis.
            - Reduced p95 API latency by 40% via query optimization and caching.

            EDUCATION
            B.S. in Computer Science, University of Transport and Communications (2018 - 2022)

            SKILLS
            Java, Spring Boot, PostgreSQL, Docker, Kubernetes, JUnit 5
            """;

    @Autowired
    private JdbcTemplate jdbc;

    private String seededRoleKey;
    private UUID createdUserId;

    @AfterEach
    void cleanUp() {
        if (seededRoleKey != null) {
            jdbc.update("DELETE FROM cv_job_postings WHERE role_key = ?", seededRoleKey);
            seededRoleKey = null;
        }
        if (createdUserId != null) {
            jdbc.update("DELETE FROM cv_check_quota_usage WHERE subject_key LIKE ?", "%:" + createdUserId);
            createdUserId = null;
        }
    }

    @Test
    void unauthenticatedRequestsAreRejectedWith401() {
        ResponseEntity<String> checkRes = post("/api/v1/cv-check", null,
                Map.of("cvText", SAMPLE_CV, "lang", "vi"), String.class);
        ResponseEntity<String> jobsRes = post("/api/v1/cv-check/jobs", null,
                Map.of("primaryRole", "Java Backend", "lang", "vi"), String.class);

        assertThat(checkRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(jobsRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void blankCvTextReturns400AndInvalidJdReturns422WithoutChargingQuota() {
        UserView user = newUser("cv-ep-val");
        createdUserId = user.id();
        String token = loginAs(user);

        ResponseEntity<String> blankRes = post("/api/v1/cv-check", token,
                Map.of("cvText", "   ", "lang", "vi"), String.class);
        assertThat(blankRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> invalidJdRes = post("/api/v1/cv-check", token,
                Map.of("cvText", SAMPLE_CV, "jobDescription", "lam game thu lien quan", "lang", "vi"),
                String.class);
        assertThat(invalidJdRes.getStatusCode().value()).isEqualTo(422);
        assertThat(invalidJdRes.getBody()).contains("cv-invalid-jd");

        Integer quota = jdbc.queryForObject(
                "SELECT COALESCE(SUM(count), 0) FROM cv_check_quota_usage WHERE subject_key LIKE ?",
                Integer.class, "%:" + user.id());
        assertThat(quota).isZero();
    }

    @Test
    void recommendJobsValidatesPrimaryRoleAndReturnsSeededPostingsFromPostgres() {
        UserView user = newUser("cv-ep-jobs");
        createdUserId = user.id();
        String token = loginAs(user);

        ResponseEntity<String> missingRole = post("/api/v1/cv-check/jobs", token,
                Map.of("primaryRole", "  ", "lang", "vi"), String.class);
        assertThat(missingRole.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        seededRoleKey = "it java backend " + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO cv_job_postings
                    (source, external_id, role_key, title, company, location, salary, work_mode, tags, description, apply_url, synced_at)
                VALUES
                    ('TestFeed', ?, ?, 'Senior Java Backend Engineer', 'FlowTech', 'Ho Chi Minh City',
                     '2500 USD', 'Hybrid', 'Java,Spring Boot,PostgreSQL',
                     'Build scalable Spring Boot services with PostgreSQL and Docker.',
                     'https://example.com/jobs/it-1', now())
                """, "ext-" + seededRoleKey, seededRoleKey);

        ResponseEntity<Map> okRes = post("/api/v1/cv-check/jobs", token,
                Map.of(
                        "primaryRole", seededRoleKey,
                        "seniority", "Senior",
                        "topSkills", List.of("Java", "Spring Boot", "PostgreSQL"),
                        "location", "Ho Chi Minh City",
                        "lang", "vi"),
                Map.class);

        assertThat(okRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(okRes.getBody()).isNotNull();
        assertThat((List<?>) okRes.getBody().get("jobs")).isNotEmpty();

        Integer quota = jdbc.queryForObject(
                "SELECT count FROM cv_check_quota_usage WHERE subject_key = ?",
                Integer.class, "jobs:" + user.id());
        assertThat(quota).isEqualTo(1);
    }
}

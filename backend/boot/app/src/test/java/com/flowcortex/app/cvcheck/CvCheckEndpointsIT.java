package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.user.api.UserView;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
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

    @Test
    void multipartPdfUploadRejectsCorruptedPdfAndInvalidJdWithoutChargingQuota() {
        UserView user = newUser("cv-ep-pdf");
        createdUserId = user.id();
        String token = loginAs(user);

        ResponseEntity<String> badPdf = postMultipartPdf(
                token, "corrupted.pdf", "not-a-valid-pdf".getBytes(StandardCharsets.UTF_8), null);
        assertThat(badPdf.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badPdf.getBody()).contains("cv-file-invalid");

        ResponseEntity<String> validPdfBadJd = postMultipartPdf(
                token, "candidate.pdf", minimalValidCvPdf(), "lam game thu lien quan");
        assertThat(validPdfBadJd.getStatusCode().value()).isEqualTo(422);
        assertThat(validPdfBadJd.getBody()).contains("cv-invalid-jd");

        Integer quota = jdbc.queryForObject(
                "SELECT COALESCE(SUM(count), 0) FROM cv_check_quota_usage WHERE subject_key LIKE ?",
                Integer.class, "%:" + user.id());
        assertThat(quota).isZero();
    }

    @Test
    void translateRejectsUnauthenticatedInvalidLangMissingScoreAndOversizedReportWithoutQuota() {
        ResponseEntity<String> unauth = post("/api/v1/cv-check/translate", null,
                Map.of("report", Map.of("overallScore", 80), "lang", "en"), String.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        UserView user = newUser("cv-ep-tr");
        createdUserId = user.id();
        String token = loginAs(user);

        ResponseEntity<String> badLang = post("/api/v1/cv-check/translate", token,
                Map.of("report", Map.of("overallScore", 80), "lang", "fr"), String.class);
        assertThat(badLang.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> missingScore = post("/api/v1/cv-check/translate", token,
                Map.of("report", Map.of("summary", "no score"), "lang", "en"), String.class);
        assertThat(missingScore.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> oversized = post("/api/v1/cv-check/translate", token,
                Map.of("report", Map.of("overallScore", 80, "padding", "x".repeat(70_000)), "lang", "en"),
                String.class);
        assertThat(oversized.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        Integer quota = jdbc.queryForObject(
                "SELECT COALESCE(SUM(count), 0) FROM cv_check_quota_usage WHERE subject_key LIKE ?",
                Integer.class, "%:" + user.id());
        assertThat(quota).isZero();
    }

    private ResponseEntity<String> postMultipartPdf(String token, String filename, byte[] bytes, String jd) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("cvFile", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        body.add("lang", "vi");
        if (jd != null) {
            body.add("jobDescription", jd);
        }
        return restTemplate.exchange("/api/v1/cv-check", HttpMethod.POST, new HttpEntity<>(body, headers),
                String.class);
    }

    private static byte[] minimalValidCvPdf() {
        String stream = "BT\n/F1 11 Tf\n50 750 Td\n16 TL\n"
                + "(Nguyen Van A - Senior Java Backend Engineer) Tj T*\n"
                + "(Email: nguyenvana@example.com | Phone: +84 912 345 678) Tj T*\n"
                + "(EXPERIENCE: Backend Engineer at Acme 2022 - Present, Spring Boot, PostgreSQL, Docker) Tj T*\n"
                + "(EDUCATION: B.S. Computer Science, UTC2 2018 - 2022) Tj T*\n"
                + "(SKILLS: Java, Spring Boot, PostgreSQL, Redis, Docker, JUnit 5) Tj T*\nET";
        List<String> objs = List.of(
                "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
                "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
                "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R"
                        + " /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n",
                "4 0 obj\n<< /Length " + stream.getBytes(StandardCharsets.UTF_8).length + " >>\nstream\n"
                        + stream + "\nendstream\nendobj\n",
                "5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n");
        StringBuilder pdf = new StringBuilder("%PDF-1.4\n");
        int[] offsets = new int[objs.size() + 1];
        for (int i = 0; i < objs.size(); i++) {
            offsets[i + 1] = pdf.toString().getBytes(StandardCharsets.UTF_8).length;
            pdf.append(objs.get(i));
        }
        int xref = pdf.toString().getBytes(StandardCharsets.UTF_8).length;
        pdf.append("xref\n0 ").append(objs.size() + 1).append("\n0000000000 65535 f \n");
        for (int i = 1; i <= objs.size(); i++) {
            pdf.append(String.format("%010d 00000 n \n", offsets[i]));
        }
        pdf.append("trailer\n<< /Size ").append(objs.size() + 1).append(" /Root 1 0 R >>\nstartxref\n")
                .append(xref).append("\n%%EOF\n");
        return pdf.toString().getBytes(StandardCharsets.UTF_8);
    }
}

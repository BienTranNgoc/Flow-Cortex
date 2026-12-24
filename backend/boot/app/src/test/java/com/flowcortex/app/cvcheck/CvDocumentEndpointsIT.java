package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.cvcheck.api.CvCheckRunRecorder;
import com.flowcortex.user.api.UserView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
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

/** The main path over HTTP, with the CV check itself switched off. */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.workflow.reaper-interval-ms=3600000",
        "flowcortex.cvcheck.enabled=false",
        "flowcortex.cvcheck.studio.enabled=true"})
@AutoConfigureTestRestTemplate
class CvDocumentEndpointsIT extends AbstractWorkflowHttpIT {

    private static final String PATH = "/api/v1/cv-check/documents";
    private static final String CV = """
            Nguyen Van An
            Email: an@example.com | Phone: 0912345678
            EXPERIENCE
            - Built REST APIs with Java and Spring Boot for the payment team.
            - Improved the response time of the busiest endpoint with caching and better queries.
            EDUCATION
            Bachelor of Information Technology, University of Technology.
            SKILLS
            Java, Spring Boot, PostgreSQL, Redis, Docker, Git.
            """;
    private static final String REPORT = "{\"overallScore\":70,\"rewrittenBullets\":[{\"section\":\"Experience\","
            + "\"original\":\"Built REST APIs\",\"improved\":\"Designed REST APIs\",\"reason\":\"stronger\"}]}";

    @Autowired
    private CvCheckRunRecorder runRecorder;

    @Autowired
    private CreditAccounts credits;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @SuppressWarnings("unchecked")
    void opensFromARecordedRunSavesRestoresAndDeletes() {
        UserView user = newUser("cv-doc-http");
        String token = loginAs(user);
        String otherToken = loginAs(newUser("cv-doc-http-other"));
        UUID run = UUID.randomUUID();
        runRecorder.recordCompleted(run, user.id(), "cv.pdf", "cv.pdf", REPORT, Instant.now(), Instant.now());
        long balance = credits.balance(user.id());

        assertThat(get(PATH, null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(open(otherToken, run).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<Map> opened = open(token, run);
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = (String) opened.getBody().get("id");
        assertThat(opened.getBody().get("title")).isEqualTo("cv.pdf");
        assertThat(opened.getBody().get("revision")).isEqualTo(1);
        Map<String, Object> suggestion = ((List<Map<String, Object>>) opened.getBody().get("suggestions")).getFirst();
        assertThat((List<?>) suggestion.get("places")).hasSize(1);
        assertThat(open(token, run).getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> save = Map.of("revision", 1, "sections", List.of(), "states", List.of());
        assertThat(put(PATH + "/" + id, token, save).getBody().get("revision")).isEqualTo(2);
        ResponseEntity<Map> stale = put(PATH + "/" + id, token, save);
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(stale.getBody().get("detail")).isEqualTo("cv-document-changed");
        assertThat(((Map<String, Object>) stale.getBody().get("document")).get("revision")).isEqualTo(2);

        ResponseEntity<List> versions = get(PATH + "/" + id + "/versions", token, List.class);
        Object version = ((Map<String, Object>) versions.getBody().getLast()).get("id");
        ResponseEntity<Map> restored = post(PATH + "/" + id + "/versions/" + version + "/restore", token,
                Map.of("revision", 2), Map.class);
        assertThat(restored.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restored.getBody().get("sections")).isEqualTo(opened.getBody().get("sections"));

        assertThat(get(PATH + "/" + id, otherToken, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(put(PATH + "/" + id, otherToken, save).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(delete(PATH + "/" + id, otherToken)).isEqualTo(HttpStatus.NOT_FOUND);

        jdbc.update("UPDATE workflow_run SET deleted_at = now() WHERE id = ?", run);
        assertThat(get(PATH + "/" + id, token, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) get(PATH + "?runId=" + run, token, List.class).getBody()).hasSize(1);

        assertThat(delete(PATH, token)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(get(PATH + "/" + id, token, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(open(token, run).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(credits.balance(user.id())).isEqualTo(balance);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(count), 0) FROM cv_check_quota_usage "
                + "WHERE subject_key LIKE ?", Integer.class, "%:" + user.id())).isZero();
    }

    private ResponseEntity<Map> open(String token, UUID run) {
        HttpHeaders headers = bearer(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("runId", run.toString());
        body.add("cvText", CV);
        return restTemplate.exchange(PATH, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private ResponseEntity<Map> put(String path, String token, Object body) {
        return restTemplate.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, bearer(token)), Map.class);
    }

    private HttpStatus delete(String path, String token) {
        return HttpStatus.valueOf(restTemplate
                .exchange(path, HttpMethod.DELETE, new HttpEntity<>(bearer(token)), String.class)
                .getStatusCode().value());
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }
}

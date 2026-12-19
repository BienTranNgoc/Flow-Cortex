package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import java.time.Duration;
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
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * The clip region block and the daily limit on the real start endpoints, with the clip provider on h3 and the
 * test IP-to-country file. Addresses come in as {@code X-Forwarded-For}, which the server trusts from loopback.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
                "flowcortex.ad-video.enabled=true",
                "flowcortex.ad-video.mc-enabled=true",
                "flowcortex.clip-guard.provider=h3",
                "flowcortex.clip-guard.geoip-db-path=${user.dir}/../../modules/workflow/src/test/resources/geoip/test-country.mmdb",
                "flowcortex.workflow.reaper-interval-ms=3600000",
                // Live rows other test classes leave in the shared database must not fill the cluster cap;
                // this class does not test that cap.
                "flowcortex.workflow.batch.max-live-rows=1000",
                "flowcortex.workflow.batch.dispatch-enabled=true",
                "flowcortex.workflow.batch.dispatch-interval=PT0.2S",
                "flowcortex.jobs.runner.enabled=true",
                "flowcortex.jobs.poll-interval=100ms"
        })
@AutoConfigureTestRestTemplate
class ClipProviderGuardIT extends AbstractWorkflowHttpIT {

    private static final String KOREA = "203.0.113.9";
    private static final String VIETNAM = "192.0.2.5";

    @Autowired
    private JdbcTemplate jdbc;

    private HttpHeaders headers(String token, String clientIp) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set("X-Forwarded-For", clientIp);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private ResponseEntity<Map> adVideoStart(UserView owner, String token, String clientIp) {
        UUID uploadId = uploadProductImage(owner, token);
        Map<String, Object> body = Map.of("productName", "Binh nuoc", "description", "Giu nhiet tot",
                "cta", "Mua ngay", "uploadIds", List.of(uploadId), "video", Map.of("aspectRatio", "9:16"),
                "templateId", "mc-v1", "mcPresetId", "mc-nu-tre");
        return restTemplate.exchange("/api/v1/ad-videos/runs", HttpMethod.POST,
                new HttpEntity<>(body, headers(token, clientIp)), Map.class);
    }

    private ResponseEntity<Map> workflowStart(UUID workflowId, String token, String clientIp) {
        return restTemplate.exchange("/api/v1/workflows/" + workflowId + "/runs", HttpMethod.POST,
                new HttpEntity<>(Map.of("input", "hello"), headers(token, clientIp)), Map.class);
    }

    private Map clipAvailability(String token, String clientIp) {
        ResponseEntity<Map> templates = restTemplate.exchange("/api/v1/ad-videos/templates", HttpMethod.GET,
                new HttpEntity<>(headers(token, clientIp)), Map.class);
        assertThat(templates.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (Map) templates.getBody().get("clipAvailability");
    }

    private long count(String table, UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE owner_id = ?", Long.class, owner);
    }

    @Test
    void anAdVideoStartFromABlockedCountryIs403AndCreatesNothing() {
        UserView owner = newUser("clip-region");
        String token = loginAs(owner);

        ResponseEntity<Map> refused = adVideoStart(owner, token, KOREA);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refused.getBody()).containsEntry("code", "CLIP_REGION_BLOCKED");
        assertThat(count("workflow_run", owner.id())).isZero();
        assertThat(count("clip_run_claim", owner.id())).isZero();
        assertThat(clipAvailability(token, KOREA)).containsEntry("available", false).containsEntry("reason", "REGION");
    }

    @Test
    void theSixthAdVideoStartOfTheDayIs429AndEachPassedStartHoldsOneLinkedClaim() {
        UserView owner = newUser("clip-limit");
        String token = loginAs(owner);

        for (int i = 1; i <= 5; i++) {
            ResponseEntity<Map> started = adVideoStart(owner, token, VIETNAM);
            assertThat(started.getStatusCode()).as("start " + i).isEqualTo(HttpStatus.OK);
        }
        ResponseEntity<Map> sixth = adVideoStart(owner, token, VIETNAM);

        assertThat(sixth.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(sixth.getBody()).containsEntry("code", "CLIP_DAILY_LIMIT").containsEntry("limit", 5);
        assertThat(sixth.getBody().get("reopensAt")).isNotNull();
        assertThat(count("workflow_run", owner.id())).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_run_claim WHERE owner_id = ? AND run_id IS NOT NULL",
                Long.class, owner.id())).isEqualTo(5);
        assertThat(count("clip_run_claim", owner.id())).isEqualTo(5);
        assertThat(clipAvailability(token, VIETNAM)).containsEntry("available", false)
                .containsEntry("reason", "DAILY_LIMIT").containsEntry("limit", 5);
    }

    @Test
    void aGenericWorkflowWithAClipStepFromABlockedCountryIs403ButATextOnlyOneIsNot() {
        UserView owner = newUser("clip-generic");
        String token = loginAs(owner);
        UUID withClip = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", "generate_video", null)).id();
        UUID textOnly = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null)).id();

        ResponseEntity<Map> refused = workflowStart(withClip, token, KOREA);
        ResponseEntity<Map> allowed = workflowStart(textOnly, token, KOREA);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refused.getBody()).containsEntry("code", "CLIP_REGION_BLOCKED");
        assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(count("clip_run_claim", owner.id())).isZero();
    }

    @Test
    void aWorkflowThatCallsAClipWorkflowFromABlockedCountryIs403AndTakesNoPlace() {
        UserView owner = newUser("clip-call");
        String token = loginAs(owner);
        UUID child = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", "generate_video", null)).id();
        UUID parent = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("call", "workflow.call", null,
                        "{\"workflowId\":\"" + child + "\"}")).id();

        ResponseEntity<Map> refused = workflowStart(parent, token, KOREA);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refused.getBody()).containsEntry("code", "CLIP_REGION_BLOCKED");
        assertThat(count("workflow_run", owner.id())).isZero();
        assertThat(count("clip_run_claim", owner.id())).isZero();
    }

    private void seedCountedClaims(UUID owner, int n) {
        for (int i = 0; i < n; i++) {
            jdbc.update("INSERT INTO clip_run_claim (id, owner_id, claimed_at) VALUES (?, ?, now())",
                    UUID.randomUUID(), owner);
        }
    }

    private ResponseEntity<Map> createBatch(UUID workflowId, String token) {
        return restTemplate.exchange("/api/v1/workflows/" + workflowId + "/batches", HttpMethod.POST,
                new HttpEntity<>(Map.of("rows", List.of("one")), headers(token, VIETNAM)), Map.class);
    }

    @Test
    void creatingABatchBelowTheLimitHoldsNoPlaceSoTheFirstRowStarts() {
        UserView owner = newUser("clip-batch-below");
        String token = loginAs(owner);
        UUID withClip = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", "generate_video", null)).id();
        seedCountedClaims(owner.id(), 4);

        ResponseEntity<Map> created = createBatch(withClip, token);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        await().atMost(Duration.ofSeconds(20)).until(() -> count("workflow_run", owner.id()) == 1);
        assertThat(count("clip_run_claim", owner.id())).as("4 seeded + the one real start").isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_run_claim WHERE owner_id = ? AND run_id IS NOT NULL",
                Long.class, owner.id())).isEqualTo(1);
    }

    @Test
    void creatingABatchAtTheLimitIsRefusedAndTakesNoPlace() {
        UserView owner = newUser("clip-batch-limit");
        String token = loginAs(owner);
        UUID withClip = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", "generate_video", null)).id();
        seedCountedClaims(owner.id(), 5);

        ResponseEntity<Map> refused = createBatch(withClip, token);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(refused.getBody()).containsEntry("code", "CLIP_DAILY_LIMIT");
        assertThat(count("clip_run_claim", owner.id())).isEqualTo(5);
    }

    private UUID uploadProductImage(UserView owner, String token) {
        ResponseEntity<Map> grant = restTemplate.exchange("/api/v1/uploads", HttpMethod.POST,
                new HttpEntity<>(Map.of("fileName", "product.png", "size", ImageFixtures.png().length),
                        headers(token, VIETNAM)), Map.class);
        assertThat(grant.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID uploadId = UUID.fromString((String) grant.getBody().get("uploadId"));
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(UPLOAD_BUCKET).key(owner.id() + "/" + uploadId).contentType("image/png"),
                    RequestBody.fromBytes(ImageFixtures.png()));
        }
        return uploadId;
    }
}

package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** A workflow's cover and sample over HTTP: who sets them, who sees them and when they disappear. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@SuppressWarnings({"unchecked", "rawtypes"})
class WorkflowShowcaseIT extends AbstractWorkflowHttpIT {

    private static final String WORKFLOWS = "/api/v1/workflows/";
    private static final String ANY_HASH = "0".repeat(64);

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${flowcortex.media.s3.bucket}")
    private String bucket;

    private UserView owner;
    private String token;
    private String viewer;
    private UUID workflowId;

    @BeforeEach
    void aPublicWorkflow() {
        owner = newUser("wf-show");
        token = loginAs(owner);
        viewer = loginAs(newUser("wf-show-viewer"));
        workflowId = newWorkflow(owner.id(), true, new NewWorkflowStep("only", "echo", null)).id();
    }

    @Test
    void theCoverShowsToReadersAndDisappearsWithTheAsset() {
        UUID assetId = image(owner.id());

        Map<String, Object> set = put("cover", token, Map.of("assetId", assetId)).getBody();

        assertThat(set).containsEntry("coverAssetId", assetId.toString());
        Map<String, Object> seen = showcase(viewer);
        assertThat((String) seen.get("coverUrl")).startsWith("http").doesNotContain("Private");
        assertThat(seen.get("coverAssetId")).isNull();
        assertThat(cards(viewer)).singleElement().satisfies(card -> assertThat(card.get("coverUrl")).isNotNull());

        jdbc.update("UPDATE space_asset SET deleted_at = now(), deleted_by = owner_id WHERE id = ?", assetId);
        assertThat(showcase(viewer).get("coverUrl")).isNull();
        assertThat(cards(viewer)).isEmpty();
    }

    @Test
    void theSampleShowsTheResultWithoutTheInputAndDisappearsWithTheRun() {
        UUID runId = run(owner.id(), "completed", "my secret input", "a public caption");

        assertThat(pin(runId).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> raw = restTemplate.exchange(WORKFLOWS + workflowId + "/showcase", HttpMethod.GET,
                entity(viewer, null), String.class);
        assertThat(raw.getBody()).contains("a public caption").doesNotContain("my secret input")
                .doesNotContain(runId.toString());
        assertThat(cards(viewer)).hasSize(1);

        assertThat(call(HttpMethod.DELETE, "/api/v1/runs/" + runId, token, null).getStatusCode().is2xxSuccessful())
                .isTrue();
        assertThat(showcase(viewer).get("sample")).isNull();
        assertThat(cards(viewer)).isEmpty();
    }

    @Test
    void aSampleOfARunThatReadADataStoreEntryShowsOnlyWhileTheEntryIsMarked() {
        UUID runId = run(owner.id(), "completed", "in", "Hello");
        jdbc.update("UPDATE run_step SET input_ref = '{data:notes}', input = 'token-1234567' WHERE run_id = ?", runId);
        jdbc.update("INSERT INTO workflow_data_store (id, workflow_id, key, data_type, value, size_bytes, created_at, "
                + "updated_at) VALUES (?, ?, 'notes', 'text', '\"token-1234567\"', 15, now(), now())",
                UUID.randomUUID(), workflowId);
        assertThat(preview(token, runId).getStatusCode().value()).isEqualTo(422);

        jdbc.update("UPDATE workflow_data_store SET readable_by_runners = true WHERE workflow_id = ?", workflowId);
        assertThat(pin(runId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(showcase(viewer).get("sample")).isNotNull();

        jdbc.update("UPDATE workflow_data_store SET readable_by_runners = false WHERE workflow_id = ?", workflowId);
        assertThat(showcase(viewer).get("sample")).isNull();
        assertThat(cards(viewer)).isEmpty();
    }

    @Test
    void onlyThePreviewedResultIsPinnedAndShown() {
        UUID runId = run(owner.id(), "completed", "in", "the first result");
        Map<String, Object> preview = preview(token, runId).getBody();
        assertThat((Map<String, Object>) preview.get("sample")).containsEntry("text", "the first result");
        assertThat(showcase(token).get("sample")).isNull();

        edit(runId, "the second result");
        assertThat(put("sample", token, confirmed(runId, preview.get("contentHash"))).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(showcase(token).get("sample")).isNull();

        assertThat(pin(runId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) showcase(viewer).get("sample")).containsEntry("text", "the second result");

        edit(runId, "a third result nobody confirmed");
        assertThat(showcase(viewer).get("sample")).isNull();
        assertThat(cards(viewer)).isEmpty();
    }

    @Test
    void aPinWithoutAHashOrOfAnUploadIsRefused() {
        UUID runId = run(owner.id(), "completed", "in", "out");
        assertThat(put("sample", token, Map.of("runId", runId)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        UUID upload = run(owner.id(), "completed", "photo.png", "{}");
        jdbc.update("UPDATE run_step SET type = 'ingest_image', outputs = ?::jsonb WHERE run_id = ?",
                "[{\"name\":\"image\",\"bucket\":\"" + bucket + "\",\"objectKey\":\"runs/" + upload
                        + "/steps/1/attempts/1/image\",\"mime\":\"image/png\",\"bytes\":10}]", upload);
        assertThat(preview(token, upload).getStatusCode().value()).isEqualTo(422);
        assertThat(put("sample", token, confirmed(upload, ANY_HASH)).getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void theOwnerRemovesBoth() {
        put("cover", token, Map.of("assetId", image(owner.id())));
        pin(run(owner.id(), "completed", "in", "out"));
        assertThat(showcase(token).get("sample")).isNotNull();

        call(HttpMethod.DELETE, WORKFLOWS + workflowId + "/cover", token, null);
        call(HttpMethod.DELETE, WORKFLOWS + workflowId + "/sample", token, null);

        assertThat(showcase(token)).satisfies(empty -> {
            assertThat(empty.get("coverUrl")).isNull();
            assertThat(empty.get("sample")).isNull();
        });
    }

    @Test
    void whatIsNotTheOwnersOrNotFinishedIsRefused() {
        UUID othersImage = image(newUser("wf-show-other").id());
        UUID othersRun = run(newUser("wf-show-other").id(), "completed", "in", "out");
        UUID failed = run(owner.id(), "error", "in", null);
        UUID echoed = run(owner.id(), "completed", "same", "same");

        assertThat(put("cover", token, Map.of("assetId", othersImage)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        Map.of(othersRun, 404, failed, 409, echoed, 422).forEach((runId, status) -> {
            assertThat(preview(token, runId).getStatusCode().value()).isEqualTo(status);
            assertThat(put("sample", token, confirmed(runId, ANY_HASH)).getStatusCode().value()).isEqualTo(status);
        });
        assertThat(showcase(token).get("sample")).isNull();
    }

    @Test
    void onlyTheOwnerChangesThemAndAPrivateWorkflowShowsNothing() {
        UUID runId = run(owner.id(), "completed", "in", "out");
        Object hash = preview(token, runId).getBody().get("contentHash");
        put("sample", token, confirmed(runId, hash));

        assertThat(put("sample", viewer, confirmed(runId, hash)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(preview(viewer, runId).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(put("cover", viewer, Map.of("assetId", UUID.randomUUID())).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.DELETE, WORKFLOWS + workflowId + "/sample", viewer, null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, WORKFLOWS + workflowId + "/showcase", null, null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        jdbc.update("UPDATE workflow SET visibility = 'private', is_shared = false WHERE id = ?", workflowId);
        assertThat(call(HttpMethod.GET, WORKFLOWS + workflowId + "/showcase", viewer, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(cards(viewer)).isEmpty();
        assertThat(cards(token)).hasSize(1);
    }

    @Test
    void aForkCarriesNeither() {
        put("cover", token, Map.of("assetId", image(owner.id())));
        pin(run(owner.id(), "completed", "in", "out"));
        jdbc.update("UPDATE workflow SET allow_fork = true WHERE id = ?", workflowId);

        ResponseEntity<Map> fork = call(HttpMethod.POST, WORKFLOWS + workflowId + "/fork", viewer, null);

        assertThat(fork.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(jdbc.queryForMap("SELECT cover_asset_id, sample_run_id, sample_hash FROM workflow WHERE id = ?",
                UUID.fromString((String) fork.getBody().get("id"))))
                .containsEntry("cover_asset_id", null).containsEntry("sample_run_id", null)
                .containsEntry("sample_hash", null);
    }

    private ResponseEntity<Map> preview(String bearer, UUID runId) {
        return call(HttpMethod.GET, WORKFLOWS + workflowId + "/sample/preview?runId=" + runId, bearer, null);
    }

    private ResponseEntity<Map> pin(UUID runId) {
        return put("sample", token, confirmed(runId, preview(token, runId).getBody().get("contentHash")));
    }

    private static Map<String, Object> confirmed(UUID runId, Object hash) {
        return Map.of("runId", runId, "contentHash", hash);
    }

    private void edit(UUID runId, String output) {
        jdbc.update("UPDATE run_step SET edited_output = ?, edited_at = now(), edit_diff_pct = 50 WHERE run_id = ?",
                output, runId);
    }

    private UUID image(UUID ownerId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO space_asset (id, space_id, owner_id, media_asset_id, source, kind, title, title_base, "
                + "title_version, bucket, object_key, mime_type, bytes, run_id, created_at) VALUES (?, ?, ?, ?, "
                + "'upload', 'image', 'Private title', 'Private title', 1, ?, ?, 'image/png', 10, ?, now())",
                id, UUID.randomUUID(), ownerId, UUID.randomUUID(), bucket, "library/" + id + ".png", UUID.randomUUID());
        return id;
    }

    private UUID run(UUID ownerId, String status, String input, String output) {
        UUID runId = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at, finished_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", runId, workflowId, ownerId, status, input, at, at);
        jdbc.update("INSERT INTO run_step (id, run_id, step_order, type, status, output, started_at, finished_at) "
                + "VALUES (?, ?, 1, 'echo', ?, ?, ?, ?)", UUID.randomUUID(), runId, status, output, at, at);
        return runId;
    }

    private Map<String, Object> showcase(String bearer) {
        return call(HttpMethod.GET, WORKFLOWS + workflowId + "/showcase", bearer, null).getBody();
    }

    private List<Map<String, Object>> cards(String bearer) {
        return restTemplate.exchange(WORKFLOWS + "showcases?ids=" + workflowId, HttpMethod.GET, entity(bearer, null),
                List.class).getBody();
    }

    private ResponseEntity<Map> put(String what, String bearer, Object body) {
        return call(HttpMethod.PUT, WORKFLOWS + workflowId + "/" + what, bearer, body);
    }

    private ResponseEntity<Map> call(HttpMethod method, String path, String bearer, Object body) {
        return restTemplate.exchange(path, method, entity(bearer, body), Map.class);
    }

    private static HttpEntity<Object> entity(String bearer, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        return new HttpEntity<>(body, headers);
    }
}

package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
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
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * The passport of a finished dub run over HTTP. The run's rows are written directly, in the shapes a real run
 * leaves, because finishing one needs the AI services.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "flowcortex.app.public-url=http://localhost:5173")
@AutoConfigureTestRestTemplate
class VideoPassportIT extends AbstractWorkflowHttpIT {

    private static final UUID DUB_WORKFLOW = UUID.fromString("6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001");
    private static final String NOT_FINISHED = "This run has no finished dubbed video yet.";
    private static final String PLAIN = "{\"voice\":\"male\"}";
    private static final Instant EXPORTED_AT = Instant.parse("2026-12-23T01:06:49.361424Z");

    @Autowired
    private JdbcTemplate jdbc;

    record OwnerPassportView(String code, String url, String qr, boolean enabled, boolean showLines,
            Instant createdAt) {
    }

    record ProblemView(int status, String detail) {
    }

    record DubRun(UUID id, UserView owner, String token) {
        String passport() {
            return "/api/v1/runs/" + id + "/passport";
        }

        String exportKey() {
            return "runs/" + id + "/steps/8/attempts/1/dubbed.mp4";
        }

        byte[] export() {
            return ("video of " + id).getBytes(StandardCharsets.UTF_8);
        }
    }

    @Test
    void creatingReturnsTheLinkAndTheSnapshotOfTheStoredFileAndCostsNothing() throws Exception {
        DubRun run = finishedDub("passport-create", PLAIN);
        long ledgerBefore = ledgerRows(run);
        Long balanceBefore = balance(run);

        ResponseEntity<OwnerPassportView> created = create(run, Map.of());

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        OwnerPassportView passport = created.getBody();
        assertThat(passport.code()).matches("[A-Za-z0-9_-]{22}");
        assertThat(passport.url()).isEqualTo("http://localhost:5173/p/" + passport.code());
        assertThat(passport.qr()).startsWith("data:image/svg+xml;base64,");
        assertThat(passport.enabled()).isTrue();
        assertThat(passport.showLines()).isFalse();
        assertThat(get(run.passport(), run.token(), OwnerPassportView.class).getBody()).isEqualTo(passport);
        assertThat(ledgerRows(run)).isEqualTo(ledgerBefore);
        assertThat(balance(run)).isEqualTo(balanceBefore);

        ResponseEntity<String> open = open(passport);
        assertThat(open.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(open.getHeaders().getCacheControl()).contains("no-store");
        assertThat(open.getBody())
                .contains("\"total\":3", "\"kept\":1", "\"edited\":1", "\"shortened\":1", "\"voice\":\"male\"",
                        "\"durationMs\":24338", "\"exportedAt\":\"" + EXPORTED_AT + "\"", "\"linesPublic\":false")
                .contains("\"sha256\":\"" + sha256(run.export()) + "\"", "\"bytes\":" + run.export().length);
    }

    @Test
    void thePublicBodyNeverHoldsHiddenLinesOrAnyIdentityOrStoragePlace() {
        DubRun run = finishedDub("passport-privacy", PLAIN);
        OwnerPassportView passport = create(run, Map.of()).getBody();
        String[] secrets = {run.id().toString(), run.owner().id().toString(), run.owner().email(), MEDIA_BUCKET,
            "objectKey", "dubbed.mp4", "clip.mp4", "runs/"};

        assertThat(open(passport).getBody()).doesNotContain(secrets)
                .doesNotContain("\"lines\"", "中文", "Bản nháp", "Người sửa", "Ngắn");

        assertThat(patch(run, Map.of("showLines", true)).getBody().showLines()).isTrue();
        assertThat(open(passport).getBody()).doesNotContain(secrets).contains("\"linesPublic\":true")
                .contains("{\"index\":1,\"startMs\":0,\"endMs\":900,\"zh\":\"中文1\",\"draft\":\"Bản nháp 1\","
                        + "\"approved\":\"Bản nháp 1\",\"voiced\":null,\"class\":\"kept\"}")
                .contains("\"approved\":\"Người sửa\",\"voiced\":null,\"class\":\"edited\"")
                .contains("\"approved\":\"Bản nháp 3\",\"voiced\":\"Ngắn\",\"class\":\"shortened\"");

        assertThat(patch(run, Map.of("showLines", false)).getBody().showLines()).isFalse();
        assertThat(open(passport).getBody()).doesNotContain("\"lines\"", "中文");
    }

    @Test
    void aRunThatDidNotRecordShorteningSaysSoUnlessItWasASalesRun() {
        DubRun plain = finishedDub("passport-unrecorded", PLAIN);
        DubRun sales = finishedDub("passport-unrecorded-sales",
                "{\"voice\":\"female\",\"sales\":{\"product\":\"Quạt mini\"}}");
        for (DubRun run : List.of(plain, sales)) {
            jdbc.update("UPDATE run_step SET output = '{\"voiced\":3}' WHERE run_id = ? AND type = 'tts'", run.id());
        }

        assertThat(open(create(plain, Map.of()).getBody()).getBody()).contains("\"shortened\":null", "\"kept\":2");
        assertThat(open(create(sales, Map.of()).getBody()).getBody()).contains("\"shortened\":0", "\"kept\":2");
    }

    @Test
    void repeatedAndSimultaneousCreationsKeepOneCodeAndItsSettings() {
        DubRun run = finishedDub("passport-twice", PLAIN);

        List<OwnerPassportView> together = IntStream.range(0, 6)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> create(run, Map.of("showLines", true)).getBody()))
                .toList().stream().map(CompletableFuture::join).toList();
        OwnerPassportView later = create(run, Map.of("showLines", false)).getBody();

        assertThat(together).extracting(OwnerPassportView::code).containsOnly(later.code());
        assertThat(later.showLines()).isTrue();
        assertThat(passports(run)).isOne();
        assertThat(create(finishedDub("passport-other-run", PLAIN), Map.of()).getBody().code())
                .isNotEqualTo(later.code());
    }

    @Test
    void switchedOffItIsGoneAndSwitchedOnTheSameCodeOpensAgain() {
        DubRun run = finishedDub("passport-switch", PLAIN);
        OwnerPassportView passport = create(run, Map.of("showLines", true)).getBody();

        assertThat(patch(run, Map.of("enabled", false)).getBody().enabled()).isFalse();
        ResponseEntity<String> closed = open(passport);
        assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(closed.getHeaders().getCacheControl()).contains("no-store");
        assertThat(closed.getBody()).doesNotContain("total", "lines", "中文", "sha256");

        OwnerPassportView reopened = patch(run, Map.of("enabled", true)).getBody();
        assertThat(reopened).isEqualTo(passport);
        assertThat(open(passport).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aRunWithoutAFinishedDubbedVideoOrWithoutItsFileIsRefusedAndGetsNoPassport() {
        for (String status : List.of("running", "waiting_approval", "error", "cancelled")) {
            DubRun run = finishedDub("passport-" + status.replace('_', '-'), PLAIN);
            jdbc.update("UPDATE workflow_run SET status = ? WHERE id = ?", status, run.id());
            assertRefused(run, NOT_FINISHED);
            // Left moving, it would be picked up by the engine.
            jdbc.update("UPDATE workflow_run SET status = 'completed' WHERE id = ?", run.id());
        }

        DubRun notADub = finishedDub("passport-not-a-dub", PLAIN);
        jdbc.update("DELETE FROM run_step WHERE run_id = ? AND type <> 'translate'", notADub.id());
        assertRefused(notADub, NOT_FINISHED);

        DubRun fileGone = finishedDub("passport-file-gone", PLAIN);
        try (S3Client store = objectStore()) {
            store.deleteObject(o -> o.bucket(MEDIA_BUCKET).key(fileGone.exportKey()));
        }
        assertRefused(fileGone, "The exported file is no longer available.");
    }

    @Test
    void anotherMembersRunIsNotFoundLikeAnUnknownOneAndNothingChanges() {
        DubRun run = finishedDub("passport-owner", PLAIN);
        OwnerPassportView passport = create(run, Map.of()).getBody();
        DubRun without = finishedDub("passport-owner-without", PLAIN);
        String intruder = loginAs(newUser("passport-intruder"));
        UUID unknown = UUID.randomUUID();

        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.GET, HttpMethod.PATCH)) {
            ProblemView foreign = refused(method, run.id(), intruder);
            ProblemView missing = refused(method, unknown, intruder);
            assertThat(foreign.detail().replace(run.id().toString(), "")).as(method.name())
                    .isEqualTo(missing.detail().replace(unknown.toString(), ""));
            refused(method, without.id(), intruder);
        }
        assertThat(get(run.passport(), run.token(), OwnerPassportView.class).getBody()).isEqualTo(passport);
        assertThat(passports(without)).isZero();
        assertThat(get(without.passport(), without.token(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void withoutATokenOnlyReadingAPassportByItsCodeIsOpen() {
        DubRun run = finishedDub("passport-anonymous", PLAIN);
        OwnerPassportView passport = create(run, Map.of()).getBody();
        String path = "/api/v1/passports/" + passport.code();

        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.GET, HttpMethod.PATCH)) {
            assertThat(send(method, run.passport(), null, Map.of("enabled", false), String.class).getStatusCode())
                    .as(method.name()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(open(passport).getStatusCode()).isEqualTo(HttpStatus.OK);
        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            assertThat(send(method, path, null, Map.of(), String.class).getStatusCode())
                    .as(method.name()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        for (String closed : List.of("/api/v1/passports", path + "/lines")) {
            assertThat(get(closed, null, String.class).getStatusCode()).as(closed).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void anUnknownOrMalformedCodeIsNotFound() {
        for (String code : List.of("A".repeat(22), "short", "A".repeat(23), "A".repeat(21) + ".")) {
            ResponseEntity<String> response = get("/api/v1/passports/" + code, null, String.class);

            assertThat(response.getStatusCode()).as(code).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        }
    }

    @Test
    void deletingTheRunClosesItsPassport() {
        DubRun run = finishedDub("passport-run-deleted", PLAIN);
        OwnerPassportView passport = create(run, Map.of()).getBody();
        assertThat(open(passport).getStatusCode()).isEqualTo(HttpStatus.OK);

        HttpHeaders asOwner = new HttpHeaders();
        asOwner.setBearerAuth(run.token());
        assertThat(restTemplate.exchange("/api/v1/runs/" + run.id(), HttpMethod.DELETE, new HttpEntity<>(asOwner),
                String.class).getStatusCode().is2xxSuccessful()).isTrue();

        assertThat(open(passport).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    /** Line 1 kept, line 2 edited by the person, line 3 shortened by the voice step. */
    private DubRun finishedDub(String prefix, String options) {
        UserView owner = newUser(prefix);
        DubRun run = new DubRun(UUID.randomUUID(), owner, loginAs(owner));
        Timestamp now = Timestamp.from(EXPORTED_AT);
        jdbc.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, options, started_at, "
                + "finished_at) VALUES (?, ?, ?, 'completed', 'clip.mp4', ?::jsonb, ?, ?)", run.id(), DUB_WORKFLOW,
                owner.id(), options, now, now);
        step(run, 4, "translate", segments("Bản nháp 1", "Bản nháp 2", "Bản nháp 3"), "[]", now);
        step(run, 5, "APPROVAL_CHECKPOINT", segments("Bản nháp 1", "Người sửa", "Bản nháp 3"), null, now);
        step(run, 7, "tts", "{\"voiced\":3,\"reworded\":[{\"index\":3,\"vi\":\"Ngắn\"}]}",
                "[{\"name\":\"voice.wav\",\"mime\":\"audio/wav\",\"bytes\":3,\"bucket\":\"" + UPLOAD_BUCKET
                        + "\",\"objectKey\":\"runs/" + run.id() + "/steps/7/voice.wav\"}]", now);
        step(run, 8, "compose_sales_dub",
                "{\"width\":1080,\"height\":1920,\"durationMs\":24338,\"voicedLines\":3}",
                "[{\"name\":\"dubbed.mp4\",\"mime\":\"video/mp4\",\"bytes\":" + run.export().length
                        + ",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + run.exportKey() + "\"}]", now);
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(MEDIA_BUCKET).key(run.exportKey()).contentType("video/mp4"),
                    RequestBody.fromBytes(run.export()));
        }
        return run;
    }

    private void step(DubRun run, int order, String type, String output, String outputs, Timestamp finishedAt) {
        jdbc.update("INSERT INTO run_step (id, run_id, step_order, type, status, output, outputs, started_at, "
                + "finished_at) VALUES (?, ?, ?, ?, 'completed', ?, ?::jsonb, ?, ?)", UUID.randomUUID(), run.id(),
                order, type, output, outputs, finishedAt, finishedAt);
    }

    private static String segments(String... texts) {
        return "{\"segments\":[" + String.join(",", IntStream.range(0, texts.length)
                .mapToObj(i -> "{\"index\":" + (i + 1) + ",\"startMs\":" + i * 1000 + ",\"endMs\":" + (i * 1000 + 900)
                        + ",\"zh\":\"中文" + (i + 1) + "\",\"vi\":\"" + texts[i] + "\"}").toList()) + "]}";
    }

    private ResponseEntity<OwnerPassportView> create(DubRun run, Map<String, Object> body) {
        return post(run.passport(), run.token(), body, OwnerPassportView.class);
    }

    private ResponseEntity<OwnerPassportView> patch(DubRun run, Map<String, Object> body) {
        return send(HttpMethod.PATCH, run.passport(), run.token(), body, OwnerPassportView.class);
    }

    private ResponseEntity<String> open(OwnerPassportView passport) {
        return get("/api/v1/passports/" + passport.code(), null, String.class);
    }

    private void assertRefused(DubRun run, String detail) {
        ResponseEntity<ProblemView> response = post(run.passport(), run.token(), Map.of(), ProblemView.class);

        assertThat(response.getStatusCode()).as(detail).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().detail()).isEqualTo(detail);
        assertThat(passports(run)).isZero();
    }

    private ProblemView refused(HttpMethod method, UUID runId, String token) {
        ResponseEntity<ProblemView> response = send(method, "/api/v1/runs/" + runId + "/passport", token,
                Map.of("enabled", false), ProblemView.class);
        assertThat(response.getStatusCode()).as(method.name()).isEqualTo(HttpStatus.NOT_FOUND);
        return response.getBody();
    }

    /** The JDK client, because the default one of the test template may not send PATCH. */
    private <T> ResponseEntity<T> send(HttpMethod method, String path, String token, Object body, Class<T> type) {
        RestTemplate client = new RestTemplate(new JdkClientHttpRequestFactory());
        client.setErrorHandler(response -> false);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return client.exchange(restTemplate.getRootUri() + path, method,
                new HttpEntity<>(method == HttpMethod.GET ? null : body, headers), type);
    }

    private long passports(DubRun run) {
        return jdbc.queryForObject("SELECT count(*) FROM video_passport WHERE run_id = ?", Long.class, run.id());
    }

    private long ledgerRows(DubRun run) {
        return jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE user_id = ?", Long.class,
                run.owner().id());
    }

    private Long balance(DubRun run) {
        return jdbc.queryForObject("SELECT max(balance) FROM credit_wallet WHERE user_id = ?", Long.class,
                run.owner().id());
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}

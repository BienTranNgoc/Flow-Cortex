package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunRequest.Source;
import com.flowcortex.workflow.api.SystemRunRequest.Step;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** System runs end to end with this test as the video worker and a fake picture port. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class SystemRunsIT extends AbstractWorkflowHttpIT {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MODEL = "nano-banana-2-lite";
    private static final String VIDEO_JOBS = "provider.video.jobs";
    private static final String AUDIO_JOBS = "media.audio.jobs";
    private static final String MEDIA_JOBS = "media.jobs";

    @MockitoBean
    private ImageGeneration images;

    @Autowired
    private SystemRuns systemRuns;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @BeforeEach
    void preparePortAndQueues() {
        when(images.providerOf(anyString())).thenReturn(Optional.of("gemini-image"));
        when(images.worstCase()).thenReturn(Duration.ofSeconds(60));
        when(images.generate(anyString(), any())).thenReturn(new ImageOutcome.Generated(
                List.of(new GeneratedImage(ImageFixtures.png(64, 36), "image/png"))));
        amqpAdmin.purgeQueue(VIDEO_JOBS, false);
    }

    @Test
    void theSeededWorkflowIsPrivateAndAnswersAsUnknown() {
        String token = loginAs(newUser("system-seed"));

        assertThat(jdbc.queryForMap("SELECT is_shared, visibility FROM workflow WHERE id = ?", FilmWorkflow.ID))
                .containsEntry("is_shared", false).containsEntry("visibility", "private");
        assertThat(get("/api/v1/workflows/" + FilmWorkflow.ID, token, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/v1/workflows/" + FilmWorkflow.ID + "/runs", token, new StartRunRequestView("go"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/v1/workflows/" + FilmWorkflow.ID + "/fork", token, null, String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void theSameKeyGivesOneRunAndOneChargeAtTheQuote() {
        UserView owner = fundedMember("system-key", 1000);
        SystemRunRequest request = sheet("Nhân vật");
        WorkflowEstimateView quote = systemRuns.quote(owner.id(), request);
        assertThat(quote.complete()).isTrue();

        CompletableFuture<RunView> first = CompletableFuture.supplyAsync(
                () -> systemRuns.start(owner.id(), request, quote.totalCredits(), "film-key"));
        CompletableFuture<RunView> second = CompletableFuture.supplyAsync(
                () -> systemRuns.start(owner.id(), request, quote.totalCredits(), "film-key"));
        UUID runId = first.join().id();

        assertThat(second.join().id()).isEqualTo(runId);
        SystemRunState state = awaitState(owner.id(), runId, "completed");
        assertThat(state.creditsCharged()).isEqualTo(quote.totalCredits());
        assertThat(state.steps().getFirst().outputs()).extracting(output -> output.name())
                .containsExactly("image-1.png");
        assertThat(runsOf(owner)).isEqualTo(1);
        assertThat(systemRuns.states(newUser("system-stranger").id(), List.of(runId))).isEmpty();
    }

    @Test
    void aChangedPriceRefusesTheStartAndASourceOfAnotherMemberIsRefused() {
        UserView owner = fundedMember("system-price", 1000);
        SystemRunRequest request = sheet("Giá");
        long total = systemRuns.quote(owner.id(), request).totalCredits();

        assertThatThrownBy(() -> systemRuns.start(owner.id(), request, total - 1, "stale"))
                .isInstanceOfSatisfying(ConflictException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("SYSTEM_RUN_PRICE_CHANGED"));
        assertThat(runsOf(owner)).isZero();

        UUID theirRun = run(owner, request, "mine");
        UserView other = fundedMember("system-borrower", 1000);
        SystemRunRequest borrowed = new SystemRunRequest("Mượn", List.of(new Step("echo", "echo", null)), "go",
                List.of(Source.output("picture", theirRun, 1, "image-1.png")));
        long price = systemRuns.quote(other.id(), borrowed).totalCredits();

        assertThatThrownBy(() -> systemRuns.start(other.id(), borrowed, price, "borrow"))
                .isInstanceOf(NotFoundException.class);
        assertThat(runsOf(other)).isZero();
    }

    @Test
    void aPictureStepReadsItsNamedSourcesInOrderAndARunBindsMoreThanTenOfThem() {
        UserView owner = fundedMember("system-many", 1000);
        UUID sheetRun = run(owner, sheet("Một"), "one");
        List<Source> sources = new ArrayList<>();
        sources.add(Source.upload("place", uploadImage(owner, ImageFixtures.png(30, 40))));
        for (int i = 1; i <= 11; i++) {
            sources.add(Source.output("sheet_" + i, sheetRun, 1, "image-1.png"));
        }
        SystemRunRequest picture = new SystemRunRequest("Cảnh",
                List.of(new Step("picture", "image.gen",
                        "{\"model\":\"" + MODEL + "\",\"prompt\":\"A scene\",\"runInput\":[\"sheet_1\",\"place\"]}")),
                null, sources);
        Mockito.clearInvocations(images);

        UUID runId = run(owner, picture, "scene");

        ArgumentCaptor<ImageRequest> asked = ArgumentCaptor.forClass(ImageRequest.class);
        Mockito.verify(images).generate(anyString(), asked.capture());
        assertThat(asked.getValue().referenceImages()).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM media_asset_binding WHERE run_id = ?", Long.class, runId))
                .isEqualTo(12);
    }

    @Test
    void aClipStepOpensOnItsPictureAndItsMemberCanRetryNeitherTheStepNorTheRun() throws Exception {
        UserView owner = fundedMember("system-retry", 1000);
        String token = loginAs(owner);
        UUID sheetRun = run(owner, sheet("Cảnh"), "sheet");
        SystemRunRequest clip = new SystemRunRequest("Clip",
                List.of(new Step("clip", "generate_video", "{\"profile\":\"vertical_ad_clip_v1\","
                        + "\"runInput\":\"picture\",\"payloadDefaults\":{\"aspectRatio\":\"16:9\","
                        + "\"fitFirstFrame\":true}}")),
                "{\"prompt\":\"A slow pan\",\"sourceRevisionId\":\"" + UUID.randomUUID() + "\"}",
                List.of(Source.output("picture", sheetRun, 1, "image-1.png")));
        RunView started = systemRuns.start(owner.id(), clip, systemRuns.quote(owner.id(), clip).totalCredits(),
                "clip-key");
        UUID runId = started.id();

        JsonNode first = receiveJob(runId, VIDEO_JOBS);
        assertThat(first.path("params").path("payload").path("aspectRatio").asString()).isEqualTo("16:9");
        assertThat(first.path("params").path("payload").path("fitFirstFrame").asBoolean()).isTrue();
        assertOnePicture(first, "runs/" + runId + "/inputs/picture");
        // Nothing is heard until a worker takes the job; then it is the end of the lease less one lease.
        assertThat(systemRuns.lastHeard(owner.id(), List.of(runId))).isEmpty();
        Instant heard = Instant.parse("2026-12-24T08:00:00Z");
        jdbc.update("UPDATE run_step SET picked_up_at = ?, lease_until = ? WHERE run_id = ?",
                java.sql.Timestamp.from(heard), java.sql.Timestamp.from(heard.plusSeconds(120)), runId);
        assertThat(systemRuns.lastHeard(owner.id(), List.of(runId))).containsExactly(Map.entry(runId, heard));
        assertThat(systemRuns.lastHeard(newUser("system-unheard").id(), List.of(runId))).isEmpty();
        fail(runId, first);
        SystemRunState failed = awaitState(owner.id(), runId, "error");
        assertThat(failed.failureCode()).isEqualTo("run_timeout");

        assertThat(post("/api/v1/runs/" + runId + "/steps/" + started.steps().getFirst().id() + "/retry", token,
                null, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("/api/v1/runs/" + runId + "/retry", token, Map.of(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aFilmRunIsReadByIdButIsNotInTheHistoryTheTrayOrTheUsageFigures() {
        UserView owner = fundedMember("system-history", 1000);
        String token = loginAs(owner);
        UUID runId = run(owner, sheet("Ẩn"), "hidden");

        assertThat(get("/api/v1/runs/" + runId, token, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        for (String path : List.of("/api/v1/runs", "/api/v1/runs/workflows", "/api/v1/runs/tray",
                "/api/v1/runs/export", "/api/v1/runs/usage-summary")) {
            assertThat(get(path, token, String.class).getBody()).as(path)
                    .doesNotContain(runId.toString(), FilmWorkflow.ID.toString());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM memory_result WHERE run_id = ?", Long.class, runId))
                .isZero();
    }

    @Test
    void onlyTheRunAskedToBeKeptReachesTheLibrary() {
        UserView owner = fundedMember("system-library", 1000);
        SystemRunRequest onTheWay = sheet("Bản nháp");
        SystemRunRequest kept = new SystemRunRequest("Phim", onTheWay.steps(), "Phim của tôi", List.of(), true);
        UUID hidden = run(owner, onTheWay, "draft");
        UUID shown = run(owner, kept, "kept");

        assertThat(jdbc.queryForObject("SELECT keep_result FROM workflow_run WHERE id = ?", Boolean.class, shown))
                .isTrue();
        // A picture run has no video, so the library of a film's maker stays empty either way.
        await(() -> jdbc.queryForObject("SELECT count(*) FROM space_asset_registration WHERE source_id IN (?, ?) "
                + "AND status = 'done'", Long.class, hidden, shown) == 2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE run_id IN (?, ?)", Long.class,
                hidden, shown)).isZero();
    }

    @Test
    void theChargesOfAFinishedFilmRunGoBackOnceAndOnlyToItsOwnerForAFilm() {
        UserView owner = fundedMember("system-refund", 1000);
        UUID runId = run(owner, sheet("Hoàn"), "refunded");
        long charged = 1000 - balance(owner);
        assertThat(charged).isPositive();

        systemRuns.refund(newUser("system-refund-stranger").id(), runId);
        assertThat(balance(owner)).isEqualTo(1000 - charged);
        jdbc.update("UPDATE workflow_run SET workflow_id = (SELECT id FROM workflow WHERE id <> ? LIMIT 1) "
                + "WHERE id = ?", FilmWorkflow.ID, runId);
        systemRuns.refund(owner.id(), runId);
        assertThat(balance(owner)).isEqualTo(1000 - charged);
        jdbc.update("UPDATE workflow_run SET workflow_id = ? WHERE id = ?", FilmWorkflow.ID, runId);

        systemRuns.refund(owner.id(), runId);
        systemRuns.refund(owner.id(), runId);

        assertThat(balance(owner)).isEqualTo(1000);
        assertThat(systemRuns.states(owner.id(), List.of(runId)).getFirst().creditsCharged()).isZero();
    }

    @Test
    void aSoundOfTheProductIsCopiedIntoTheRunAndBoundLikeItsOtherInputs() {
        UserView owner = fundedMember("system-stock", 1000);
        String key = "content/film-music/" + UUID.randomUUID() + ".mp3";
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(MEDIA_BUCKET).key(key).contentType("audio/mpeg"),
                    RequestBody.fromBytes("tune".getBytes(StandardCharsets.UTF_8)));
        }

        UUID runId = run(owner, stock(key), "stock");

        assertThat(jdbc.queryForObject("SELECT a.object_key FROM media_asset_binding b JOIN media_asset a "
                + "ON a.id = b.asset_id WHERE b.run_id = ? AND b.binding_key = 'music'", String.class, runId))
                .isEqualTo("runs/" + runId + "/inputs/music");
        assertThatThrownBy(() -> run(owner, stock("content/film-music/not-there.mp3"), "missing"))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> run(owner, stock("runs/" + runId + "/inputs/music"), "outside"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(runsOf(owner)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM media_asset WHERE owner_id = ?", Long.class,
                owner.id())).isEqualTo(1);
    }

    @Test
    void hearingASoundCostsNothingAlsoWithoutCreditsAndAnswersWithTheHeardWords() throws Exception {
        UserView owner = fundedMember("system-hear", 0);
        String key = "content/film-music/" + UUID.randomUUID() + ".mp3";
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(MEDIA_BUCKET).key(key).contentType("audio/mpeg"),
                    RequestBody.fromBytes("line".getBytes(StandardCharsets.UTF_8)));
        }
        SystemRunRequest hearing = new SystemRunRequest("Nghe", List.of(new Step("hear", "hear_speech",
                "{\"language\":\"vi\",\"runInput\":[{\"source\":\"line\",\"as\":\"audio\"}]}")), null,
                List.of(Source.stock("line", key)));
        WorkflowEstimateView quote = systemRuns.quote(owner.id(), hearing);
        assertThat(quote.complete()).isTrue();
        assertThat(quote.totalCredits()).isZero();

        UUID runId = systemRuns.start(owner.id(), hearing, 0, "hear-key").id();
        JsonNode job = receiveJob(runId, AUDIO_JOBS);
        assertThat(job.path("capability").asString()).isEqualTo("hear_speech");
        assertThat(job.path("maxRuntimeSeconds").asInt()).isEqualTo(120);
        assertThat(job.path("params")).isEqualTo(JSON.readTree("{\"language\":\"vi\"}"));
        assertThat(job.path("inputs").size()).isEqualTo(1);
        assertThat(job.path("inputs").get(0).path("key").asString()).isEqualTo("audio");
        String words = "{\"words\":[{\"word\":\"Xin\",\"startMs\":120,\"endMs\":400}]}";
        answer("media", runId, job, "\"status\":\"completed\",\"outputs\":[],\"data\":" + words);

        SystemRunState state = awaitState(owner.id(), runId, "completed");
        assertThat(JSON.readTree(state.steps().getFirst().output()).path("words"))
                .isEqualTo(JSON.readTree(words).path("words"));
        assertThat(state.creditsCharged()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE run_id = ?", Long.class, runId))
                .isZero();
        assertThat(balance(owner)).isZero();
    }

    @Test
    void framesOfAClipCostNothingAlsoWithoutCreditsAndNoFrameIsAnAnswer() throws Exception {
        UserView owner = fundedMember("system-frames", 0);
        String clip = "content/film-music/" + UUID.randomUUID() + ".mp4";
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(MEDIA_BUCKET).key(clip).contentType("video/mp4"),
                    RequestBody.fromBytes("clip".getBytes(StandardCharsets.UTF_8)));
        }
        SystemRunRequest looking = new SystemRunRequest("Xem", List.of(new Step("look", "clip_frames",
                "{\"atMs\":[500,1750,3000,4250],\"runInput\":[{\"source\":\"clip\",\"as\":\"video\"}]}")), null,
                List.of(Source.stock("clip", clip)));
        WorkflowEstimateView quote = systemRuns.quote(owner.id(), looking);
        assertThat(quote.complete()).isTrue();
        assertThat(quote.totalCredits()).isZero();

        for (int frames : new int[] {4, 0}) {
            UUID runId = systemRuns.start(owner.id(), looking, 0, "frames-key-" + frames).id();
            JsonNode job = receiveJob(runId, MEDIA_JOBS);
            assertThat(job.path("capability").asString()).isEqualTo("clip_frames");
            assertThat(job.path("maxRuntimeSeconds").asInt()).isEqualTo(120);
            assertThat(job.path("params")).isEqualTo(JSON.readTree("{\"atMs\":[500,1750,3000,4250]}"));
            assertThat(job.path("inputs").size()).isEqualTo(1);
            assertThat(job.path("inputs").get(0).path("key").asString()).isEqualTo("video");
            String outputs = frames == 0 ? "" : storedPicture(job.path("outputPrefix").asString() + "frames.jpg");
            answer("media", runId, job, "\"status\":\"completed\",\"outputs\":[" + outputs
                    + "],\"data\":{\"frames\":" + frames + "}");

            SystemRunState state = awaitState(owner.id(), runId, "completed");
            assertThat(JSON.readTree(state.steps().getFirst().output()).path("frames").asInt(-1)).isEqualTo(frames);
            assertThat(state.creditsCharged()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE run_id = ?", Long.class, runId))
                    .isZero();
        }
        assertThat(balance(owner)).isZero();
    }

    private static String storedPicture(String key) {
        byte[] body = "picture".getBytes(StandardCharsets.UTF_8);
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(MEDIA_BUCKET).key(key).contentType("image/jpeg"),
                    RequestBody.fromBytes(body));
        }
        return "{\"name\":\"frames.jpg\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + key
                + "\",\"mime\":\"image/jpeg\",\"bytes\":" + body.length + "}";
    }

    private static SystemRunRequest stock(String key) {
        return new SystemRunRequest("Nhạc", List.of(new Step("echo", "echo", null)), "go",
                List.of(Source.stock("music", key)));
    }

    private long balance(UserView member) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, member.id());
    }

    private static SystemRunRequest sheet(String title) {
        return new SystemRunRequest(title, List.of(new Step("sheet", "image.gen",
                "{\"model\":\"" + MODEL + "\",\"prompt\":\"A character sheet\"}")), null, List.of());
    }

    private UUID run(UserView owner, SystemRunRequest request, String key) {
        UUID runId = systemRuns.start(owner.id(), request,
                systemRuns.quote(owner.id(), request).totalCredits(), key).id();
        awaitState(owner.id(), runId, "completed");
        return runId;
    }

    private SystemRunState awaitState(UUID ownerId, UUID runId, String status) {
        await(() -> systemRuns.states(ownerId, List.of(runId)).stream()
                .anyMatch(state -> status.equals(state.status())));
        return systemRuns.states(ownerId, List.of(runId)).getFirst();
    }

    private static void assertOnePicture(JsonNode job, String objectKey) {
        assertThat(job.path("inputs").size()).isEqualTo(1);
        assertThat(job.path("inputs").get(0).path("objectKey").asString()).isEqualTo(objectKey);
    }

    private UserView fundedMember(String prefix, long balance) {
        UserView member = newUser(prefix);
        await(() -> jdbc.queryForObject("SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    private long runsOf(UserView owner) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ?", Long.class, owner.id());
    }

    private UUID uploadImage(UserView owner, byte[] bytes) {
        ResponseEntity<UploadView> grant = post("/api/v1/uploads", loginAs(owner),
                new UploadRequestView("photo.png", (long) bytes.length), UploadView.class);
        assertThat(grant.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID uploadId = grant.getBody().uploadId();
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(UPLOAD_BUCKET).key(owner.id() + "/" + uploadId)
                    .contentType("image/png"), RequestBody.fromBytes(bytes));
        }
        return uploadId;
    }

    private JsonNode receiveJob(UUID runId, String queue) throws Exception {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline)) {
            Message message = rabbit.receive(queue, 500);
            if (message != null) {
                JsonNode job = JSON.readTree(message.getBody());
                if (runId.toString().equals(job.path("runId").asString())) {
                    return job;
                }
            }
        }
        throw new AssertionError("No job of run " + runId + " reached " + queue);
    }

    private void fail(UUID runId, JsonNode job) {
        answer("provider", runId, job, "\"status\":\"error\",\"error\":{\"code\":\"run_timeout\","
                + "\"message\":\"too slow\",\"retryable\":true}");
    }

    private void answer(String exchange, UUID runId, JsonNode job, String result) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setCorrelationId(runId.toString());
        String body = "{\"schemaVersion\":\"1\",\"jobId\":\"" + job.path("jobId").asString() + "\",\"runId\":\""
                + runId + "\",\"attempt\":" + job.path("attempt").asInt() + ",\"deliveryCount\":0," + result
                + ",\"finishedAt\":\"" + Instant.now() + "\",\"workerId\":\"test-worker\"}";
        rabbit.send(exchange, "result", new Message(body.getBytes(StandardCharsets.UTF_8), properties));
    }

    private static void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Condition not met within " + WAIT);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting", e);
            }
        }
    }

    record UploadRequestView(String fileName, Long size) {
    }

    record UploadView(UUID uploadId) {
    }
}

package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideoPlan.Audio;
import com.flowcortex.workflow.api.ComposedVideoPlan.Scene;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Composed videos end to end with this test as both workers and a fake picture port: the run's jobs, files, title and
 * credits, the retries, the refused starts, and that the workflow behind them stays out of workflow management.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.composed-video.enabled=true",
        "flowcortex.credits.enabled=true",
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class ComposedVideoRoundTripIT extends AbstractWorkflowHttpIT {

    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MODEL = "nano-banana-2-lite";
    private static final String RENDER_JOBS = "media.render.jobs";

    @MockitoBean
    private ImageGeneration images;

    @Autowired
    private ComposedVideos videos;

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
        for (String queue : List.of("provider.jobs", RENDER_JOBS)) {
            amqpAdmin.purgeQueue(queue, false);
        }
    }

    @AfterEach
    void switchBackOn() {
        ReflectionTestUtils.setField(videos, "enabled", true);
    }

    @Test
    void theSeededWorkflowIsPrivateEmptyAndAnswersAsUnknown() {
        UserView member = newUser("composed-seed");
        String token = loginAs(member);
        String id = ComposedVideoWorkflow.ID.toString();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT name, is_shared, visibility, status FROM workflow WHERE id = ?", ComposedVideoWorkflow.ID);
        assertThat(row).containsEntry("name", "Video theo kịch bản").containsEntry("is_shared", false)
                .containsEntry("visibility", "private").containsEntry("status", "published");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_step WHERE workflow_id = ?", Long.class,
                ComposedVideoWorkflow.ID)).isZero();
        assertThat(get("/api/v1/workflows", token, String.class).getBody()).doesNotContain(id);
        assertThat(get("/api/v1/marketplace/workflows?size=50", token, String.class).getBody()).doesNotContain(id);
        assertThat(get("/api/v1/workflows/" + id, token, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/v1/workflows/" + id + "/runs", token, new StartRunRequestView("go"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/v1/workflows/" + id + "/fork", token, null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange("/api/v1/workflows/" + id + "/schedule", HttpMethod.PUT,
                scheduleRequest(token), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void threeScenesWithAPhotoBecomeOneVideoChargedAtTheQuote() throws Exception {
        UserView owner = fundedMember("composed-round-trip", 1000);
        String token = loginAs(owner);
        UUID photo = uploadImage(owner, ImageFixtures.png());
        ComposedVideoPlan plan = ComposedVideoPlan.of("Quán cà phê", Audio.VOICE_FEMALE, List.of(
                new Scene("Sáng sớm quán mở cửa", null, "A cafe at sunrise"),
                new Scene("Ly sữa đá mát lạnh", photo, null),
                new Scene("Ghé quán hôm nay nhé", null, "Friends over coffee")));
        when(images.generate(anyString(), any())).thenReturn(
                picture(ImageFixtures.png(64, 48), "image/png"), picture(ImageFixtures.webp(), "image/webp"));
        String workflowsBefore = get("/api/v1/workflows", token, String.class).getBody();
        String countsBefore = get("/api/v1/workflows/counts", token, String.class).getBody();

        WorkflowEstimateView quote = videos.quote(owner.id(), plan);
        assertThat(quote.complete()).isTrue();
        assertThat(quote.steps()).extracting(WorkflowEstimateView.Line::type).containsExactly("generate_speech",
                "image.gen", "still", "still", "image.gen", "still", "concat_video");
        CompletableFuture<RunView> first = CompletableFuture.supplyAsync(
                () -> videos.start(owner.id(), plan, quote.totalCredits(), false, "composed-key"));
        CompletableFuture<RunView> second = CompletableFuture.supplyAsync(
                () -> videos.start(owner.id(), plan, quote.totalCredits(), false, "composed-key"));
        UUID runId = first.join().id();
        assertThat(second.join().id()).isEqualTo(runId);

        JsonNode speechJob = receiveJob("provider.jobs", runId, 1);
        JsonNode payload = speechJob.path("params").path("payload");
        assertThat(payload.path("script").asString())
                .isEqualTo("Sáng sớm quán mở cửa\nLy sữa đá mát lạnh\nGhé quán hôm nay nhé");
        assertThat(payload.path("voiceGender").asString()).isEqualTo("female");
        completeSpeech(runId, speechJob, 24_000);

        JsonNode firstMotion = receiveJob(RENDER_JOBS, runId, 3);
        assertOneImage(firstMotion, "runs/" + runId + "/steps/2/attempts/1/image-1.png");
        assertParams(firstMotion, "zoom_in");
        completeMedia(runId, firstMotion, "still.mp4");
        JsonNode photoMotion = receiveJob(RENDER_JOBS, runId, 4);
        assertOneImage(photoMotion, "runs/" + runId + "/inputs/image_1");
        assertParams(photoMotion, "zoom_out");
        completeMedia(runId, photoMotion, "still.mp4");
        JsonNode thirdMotion = receiveJob(RENDER_JOBS, runId, 6);
        assertOneImage(thirdMotion, "runs/" + runId + "/steps/5/attempts/1/image-1.webp");
        assertParams(thirdMotion, "zoom_in");
        completeMedia(runId, thirdMotion, "still.mp4");

        JsonNode join = receiveJob(RENDER_JOBS, runId, 7);
        assertThat(join.path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactly("clip_1", "clip_2", "clip_3", "narration");
        assertThat(join.path("inputs")).extracting(input -> input.path("objectKey").asString())
                .containsExactly(motionKey(runId, 3), motionKey(runId, 4), motionKey(runId, 6),
                        "runs/" + runId + "/steps/1/attempts/1/speech.wav");
        assertThat(join.path("params").path("aspectRatio").asString()).isEqualTo("9:16");
        assertThat(join.path("params").path("durationPolicy").asString()).isEqualTo("match_audio");
        assertThat(join.path("params").size()).isEqualTo(2);
        completeMedia(runId, join, "video.mp4");

        RunView finished = pollUntil(owner.id(), runId, run -> "completed".equals(run.status()), WAIT);
        assertThat(finished.steps()).hasSize(7).allMatch(step -> "completed".equals(step.status()));
        assertThat(get("/api/v1/runs/" + runId + "/steps/7/outputs/video.mp4/url", token, String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/api/v1/runs", token, String.class).getBody()).contains("Quán cà phê");
        assertThat(charged(runId)).isEqualTo(quote.totalCredits());
        assertThat(get("/api/v1/workflows", token, String.class).getBody()).isEqualTo(workflowsBefore);
        assertThat(get("/api/v1/workflows/counts", token, String.class).getBody()).isEqualTo(countsBefore);
        assertThat(runsOf(owner)).isEqualTo(1);
        assertThat(get("/api/v1/runs/" + runId, loginAs(newUser("composed-stranger")), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aRetriedMotionStepReadsItsOwnPhotoAndARetriedRunReusesTheEarlierFiles() throws Exception {
        UserView owner = fundedMember("composed-retry", 1000);
        String token = loginAs(owner);
        ComposedVideoPlan plan = ComposedVideoPlan.of("Hai ảnh", Audio.NONE, List.of(
                new Scene("", uploadImage(owner, ImageFixtures.png()), null),
                new Scene("", uploadImage(owner, ImageFixtures.png(30, 40)), null)));
        RunView started = videos.start(owner.id(), plan, videos.quote(owner.id(), plan).totalCredits(), false,
                "retry-key");
        UUID runId = started.id();
        // Turned off with the run going: nothing below, the retries included, is stopped by it.
        ReflectionTestUtils.setField(videos, "enabled", false);
        assertThatThrownBy(() -> videos.quote(owner.id(), plan)).isInstanceOf(ResponseStatusException.class);
        completeMedia(runId, receiveJob(RENDER_JOBS, runId, 1), "still.mp4");
        JsonNode failing = receiveJob(RENDER_JOBS, runId, 2);
        assertOneImage(failing, "runs/" + runId + "/inputs/image_2");
        failMedia(runId, failing);
        pollUntil(owner.id(), runId, run -> "error".equals(run.status()), WAIT);

        assertThat(post("/api/v1/runs/" + runId + "/steps/" + started.steps().get(1).id() + "/retry", token, null,
                String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode retried = receiveJob(RENDER_JOBS, runId, 2);
        assertThat(retried.path("attempt").asInt()).isEqualTo(2);
        assertOneImage(retried, "runs/" + runId + "/inputs/image_2");
        completeMedia(runId, retried, "still.mp4");
        completeMedia(runId, receiveJob(RENDER_JOBS, runId, 3), "video.mp4");
        pollUntil(owner.id(), runId, run -> "completed".equals(run.status()), WAIT);

        ResponseEntity<RunResponseView> again = post("/api/v1/runs/" + runId + "/retry", token,
                Map.of("fromStepOrder", 3), RunResponseView.class);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID newRunId = again.getBody().id();
        JsonNode join = receiveJob(RENDER_JOBS, newRunId, 3);
        assertThat(join.path("inputs")).extracting(input -> input.path("objectKey").asString())
                .hasSize(2).allMatch(key -> key.startsWith("runs/" + newRunId + "/"));
        completeMedia(newRunId, join, "video.mp4");
        pollUntil(owner.id(), newRunId, run -> "completed".equals(run.status()), WAIT);
    }

    @Test
    void aPictureStepThatFailsForASystemReasonIsRefundedAndNothingLaterIsCharged() throws Exception {
        UserView owner = fundedMember("composed-picture-failure", 1000);
        ComposedVideoPlan plan = ComposedVideoPlan.of("Hai cảnh", Audio.NONE, List.of(
                new Scene("", null, "A cafe"), new Scene("", null, "A garden")));
        when(images.generate(anyString(), any())).thenReturn(picture(ImageFixtures.png(), "image/png"),
                new ImageOutcome.Failed(ImageOutcome.Reason.VENDOR_UNAVAILABLE, "503", null));
        WorkflowEstimateView quote = videos.quote(owner.id(), plan);
        UUID runId = videos.start(owner.id(), plan, quote.totalCredits(), false, "failure-key").id();

        completeMedia(runId, receiveJob(RENDER_JOBS, runId, 2), "still.mp4");
        pollUntil(owner.id(), runId, run -> "error".equals(run.status()), WAIT);

        assertThat(charged(runId))
                .isEqualTo(quote.steps().get(0).credits() + quote.steps().get(1).credits());
    }

    @Test
    void aRefusedStartCreatesNoRunAndChargesNothing() {
        UserView owner = fundedMember("composed-refused", 1000);
        UUID theirs = uploadImage(newUser("composed-other"), ImageFixtures.png());
        ComposedVideoPlan borrowed = ComposedVideoPlan.of("Ảnh người khác", Audio.NONE,
                List.of(new Scene("", theirs, null)));
        ComposedVideoPlan expired = ComposedVideoPlan.of("Ảnh đã hết hạn", Audio.NONE,
                List.of(new Scene("", UUID.randomUUID(), null)));
        ComposedVideoPlan drawn = ComposedVideoPlan.of("Một cảnh", Audio.NONE,
                List.of(new Scene("", null, "A cafe")));
        long total = videos.quote(owner.id(), drawn).totalCredits();

        for (ComposedVideoPlan plan : List.of(borrowed, expired)) {
            long price = videos.quote(owner.id(), plan).totalCredits();
            assertThatThrownBy(() -> videos.start(owner.id(), plan, price, false, UUID.randomUUID().toString()))
                    .isInstanceOf(UploadRejectedException.class);
        }
        // A rate that changed between the quote and the start shows as a total other than the agreed one.
        assertThatThrownBy(() -> videos.start(owner.id(), drawn, total - 1, false, "stale-price"))
                .isInstanceOfSatisfying(ConflictException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("COMPOSED_VIDEO_PRICE_CHANGED"));
        jdbc.update("UPDATE credit_wallet SET balance = 1 WHERE user_id = ?", owner.id());
        assertThatThrownBy(() -> videos.start(owner.id(), drawn, total, false, "no-credits"))
                .isInstanceOf(InsufficientCreditsException.class);

        assertThat(runsOf(owner)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE user_id = ? AND run_id IS NOT NULL",
                Long.class, owner.id())).isZero();
    }

    private static HttpEntity<Object> scheduleRequest(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return new HttpEntity<>(Map.of("frequency", "daily", "time", "08:00"), headers);
    }

    private UserView fundedMember(String prefix, long balance) {
        UserView member = newUser(prefix);
        await(() -> jdbc.queryForObject("SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    private long charged(UUID runId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END), 0) "
                + "FROM credit_ledger WHERE run_id = ?", Long.class, runId);
    }

    private long runsOf(UserView owner) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ?", Long.class, owner.id());
    }

    private UUID uploadImage(UserView owner, byte[] bytes) {
        ResponseEntity<UploadView> grant = post("/api/v1/uploads", loginAs(owner),
                new UploadRequestView("photo.png", (long) bytes.length), UploadView.class);
        assertThat(grant.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID uploadId = grant.getBody().uploadId();
        put(UPLOAD_BUCKET, owner.id() + "/" + uploadId, "image/png", bytes);
        return uploadId;
    }

    private static ImageOutcome picture(byte[] bytes, String mime) {
        return new ImageOutcome.Generated(List.of(new GeneratedImage(bytes, mime)));
    }

    private JsonNode receiveJob(String queue, UUID runId, int stepOrder) throws Exception {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline)) {
            Message message = rabbit.receive(queue, 500);
            if (message != null) {
                JsonNode job = JSON.readTree(message.getBody());
                if (runId.toString().equals(job.path("runId").asString())
                        && job.path("stepOrder").asInt() == stepOrder) {
                    return job;
                }
            }
        }
        throw new AssertionError("No job of step " + stepOrder + " of run " + runId + " reached " + queue);
    }

    private static void assertOneImage(JsonNode job, String objectKey) {
        assertThat(job.path("inputs").size()).isEqualTo(1);
        assertThat(job.path("inputs").get(0).path("key").asString()).isEqualTo("image");
        assertThat(job.path("inputs").get(0).path("objectKey").asString()).isEqualTo(objectKey);
    }

    private static void assertParams(JsonNode job, String motion) {
        assertThat(job.path("params").size()).isEqualTo(2);
        assertThat(job.path("params").path("motion").asString()).isEqualTo(motion);
        assertThat(job.path("params").path("durationSec").asDouble()).isBetween(3.0, 20.0);
    }

    private static String motionKey(UUID runId, int stepOrder) {
        return "runs/" + runId + "/steps/" + stepOrder + "/attempts/1/still.mp4";
    }

    private void completeSpeech(UUID runId, JsonNode job, int durationMs) {
        String outputs = stored(job, "speech.wav", "audio/wav") + "," + stored(job, "manifest.json",
                "application/json");
        publish("provider", runId, job, "completed", "\"outputs\":[" + outputs + "],\"data\":{"
                + "\"profile\":\"vi_voice_v1\",\"durationMs\":" + durationMs
                + ",\"provider\":\"fixture\",\"voice\":\"silence\",\"speed\":\"+0%\",\"sourceRevisionId\":\""
                + job.path("params").path("payload").path("sourceRevisionId").asString()
                + "\",\"idempotencyKey\":\"" + "a".repeat(64) + "\",\"format\":\"wav\"}");
    }

    private void completeMedia(UUID runId, JsonNode job, String name) {
        publish("media", runId, job, "completed",
                "\"outputs\":[" + stored(job, name, "video/mp4") + "],\"data\":{\"durationMs\":3000}");
    }

    private void failMedia(UUID runId, JsonNode job) {
        publish("media", runId, job, "error",
                "\"error\":{\"code\":\"run_timeout\",\"message\":\"too slow\",\"retryable\":true}");
    }

    /** Stores a file where the job says to and returns its entry of the result's outputs. */
    private static String stored(JsonNode job, String name, String mime) {
        String key = job.path("outputPrefix").asString() + name;
        byte[] body = "fixture".getBytes(StandardCharsets.UTF_8);
        put(MEDIA_BUCKET, key, mime, body);
        return "{\"name\":\"" + name + "\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + key
                + "\",\"mime\":\"" + mime + "\",\"bytes\":" + body.length + "}";
    }

    private void publish(String exchange, UUID runId, JsonNode job, String status, String rest) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setCorrelationId(runId.toString());
        String body = "{\"schemaVersion\":\"1\",\"jobId\":\"" + job.path("jobId").asString() + "\",\"runId\":\""
                + runId + "\",\"attempt\":" + job.path("attempt").asInt() + ",\"deliveryCount\":0,\"status\":\""
                + status + "\"," + rest + ",\"finishedAt\":\"" + Instant.now() + "\",\"workerId\":\"test-worker\"}";
        rabbit.send(exchange, "result", new Message(body.getBytes(StandardCharsets.UTF_8), properties));
    }

    private static void put(String bucket, String key, String mime, byte[] body) {
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(bucket).key(key).contentType(mime),
                    RequestBody.fromBytes(body));
        }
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

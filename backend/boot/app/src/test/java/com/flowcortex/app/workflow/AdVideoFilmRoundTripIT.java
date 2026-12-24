package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.user.api.UserView;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The seeded product film over HTTP and the real queues; the test plays both workers. */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
                "flowcortex.ad-video.enabled=true",
                "flowcortex.ad-video.film-enabled=true",
                "flowcortex.ad-video.parallel-clips-enabled=true",
                "flowcortex.workflow.reaper-interval-ms=3600000"
        })
@AutoConfigureTestRestTemplate
class AdVideoFilmRoundTripIT extends AbstractWorkflowHttpIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final Duration QUIET = Duration.ofMillis(700);
    private static final List<String> SCENES = List.of(
            "The bottle stands on a wooden table", "Morning light moves over the bottle", "A hand lifts the bottle");

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @BeforeEach
    void drainQueues() {
        amqpAdmin.purgeQueue("provider.video.jobs", false);
        amqpAdmin.purgeQueue("media.render.jobs", false);
    }

    @Test
    void runsTheThreeScenesInOrderThenJoinsThem() {
        UserView owner = newUser("film-ok");
        UUID runId = startFilm(owner);

        String revision = null;
        for (int scene = 1; scene <= 3; scene++) {
            JsonNode job = receiveJob(runId, "provider.video.jobs", "generate_video", WAIT);
            assertThat(job).as("clip " + scene).isNotNull();
            assertThat(job.get("stepOrder").asInt()).isEqualTo(scene);
            JsonNode payload = job.get("params").get("payload");
            assertThat(payload.get("prompt").asString()).contains(SCENES.get(scene - 1));
            assertThat(payload.get("aspectRatio").asString()).isEqualTo("16:9");
            assertThat(payload.get("imageUse").asString()).isEqualTo("reference");
            assertThat(payload.get("durationSeconds").asInt()).isEqualTo(10);
            assertThat(job.get("inputs").get(0).get("key").asString()).isEqualTo("image_1");
            if (revision == null) {
                revision = payload.get("sourceRevisionId").asString();
                assertThat(receiveJob(runId, "provider.video.jobs", "generate_video", QUIET)).isNull();
            }
            assertThat(payload.get("sourceRevisionId").asString()).isEqualTo(revision);
            publishClip(runId, job, revision);
        }

        JsonNode join = receiveJob(runId, "media.render.jobs", "concat_video", WAIT);
        assertThat(join).isNotNull();
        assertThat(join.get("inputs").valueStream().filter(input -> input.get("key").asString().startsWith("clip_"))
                .map(input -> input.get("key").asString() + input.get("objectKey").asString().replaceAll(
                        ".*(/steps/\\d+/).*", "$1")).toList())
                .containsExactly("clip_1/steps/1/", "clip_2/steps/2/", "clip_3/steps/3/");
        JsonNode params = join.get("params");
        assertThat(params.get("aspectRatio").asString()).isEqualTo("16:9");
        assertThat(params.get("backgroundMusic").asBoolean()).isTrue();
        assertThat(params.get("aiNote").asBoolean()).isTrue();
        publishFilm(runId, join);

        var completed = pollUntil(owner.id(), runId, run -> "completed".equals(run.status()), WAIT);
        assertThat(completed.steps()).hasSize(4)
                .allSatisfy(step -> assertThat(step.status()).isEqualTo("completed"));
    }

    @Test
    void aFailedSecondClipEndsTheRunWithoutAJoinAndKeepsTheFirstClip() {
        UserView owner = newUser("film-fail");
        UUID runId = startFilm(owner);
        JsonNode first = receiveJob(runId, "provider.video.jobs", "generate_video", WAIT);
        assertThat(first).isNotNull();
        publishClip(runId, first, first.get("params").get("payload").get("sourceRevisionId").asString());
        JsonNode second = receiveJob(runId, "provider.video.jobs", "generate_video", WAIT);
        assertThat(second).isNotNull();

        publishResult("provider", resultHead(runId, second) + "\"status\":\"error\","
                + "\"error\":{\"code\":\"provider_request_failed\",\"message\":\"clip two failed\","
                + "\"retryable\":false},\"finishedAt\":\"" + Instant.now() + "\",\"workerId\":\"film-it\"}", runId);

        var failed = pollUntil(owner.id(), runId, run -> "error".equals(run.status()), WAIT);
        assertThat(failed.errorMessage()).isEqualTo("clip two failed");
        assertThat(failed.steps().get(0).status()).isEqualTo("completed");
        assertThat(failed.steps().get(1).status()).isEqualTo("error");
        assertThat(receiveJob(runId, "provider.video.jobs", "generate_video", QUIET)).isNull();
        assertThat(receiveJob(runId, "media.render.jobs", "concat_video", QUIET)).isNull();
    }

    private UUID startFilm(UserView owner) {
        String token = loginAs(owner);
        Map<String, Object> body = Map.of("productName", "Binh nuoc", "description", "Giu nhiet tot",
                "uploadIds", List.of(uploadProductImage(owner, token)), "video", Map.of("aspectRatio", "16:9"),
                "templateId", "film-v1", "sceneTexts", SCENES);
        ResponseEntity<RunResponseView> started = post("/api/v1/ad-videos/runs", token, body, RunResponseView.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        return started.getBody().id();
    }

    private void publishClip(UUID runId, JsonNode job, String revision) {
        String key = "runs/" + runId + "/steps/" + job.get("stepOrder").asInt() + "/attempts/1/clip.mp4";
        putVideo(key);
        publishResult("provider", resultHead(runId, job) + "\"status\":\"completed\","
                + "\"outputs\":[{\"name\":\"clip.mp4\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + key
                + "\",\"mime\":\"video/mp4\",\"bytes\":4}],"
                + "\"data\":{\"profile\":\"vertical_ad_clip_v2\",\"durationSeconds\":10,\"provider\":\"fixture\","
                + "\"model\":\"fixture-clip\",\"aspectRatio\":\"16:9\",\"resolution\":\"480p\","
                + "\"sourceRevisionId\":\"" + revision + "\",\"idempotencyKey\":\"" + "b".repeat(64)
                + "\",\"providerTaskId\":\"film-clip-" + job.get("stepOrder").asInt() + "\",\"format\":\"mp4\"},"
                + "\"finishedAt\":\"" + Instant.now() + "\",\"workerId\":\"film-it\"}", runId);
    }

    private void publishFilm(UUID runId, JsonNode job) {
        String key = "runs/" + runId + "/steps/4/attempts/1/video.mp4";
        putVideo(key);
        publishResult("media", resultHead(runId, job) + "\"status\":\"completed\","
                + "\"outputs\":[{\"name\":\"video.mp4\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + key
                + "\",\"mime\":\"video/mp4\",\"bytes\":4}],"
                + "\"data\":{\"durationMs\":30000,\"width\":1920,\"height\":1080},\"finishedAt\":\"" + Instant.now()
                + "\",\"workerId\":\"film-it\"}", runId);
    }

    private static String resultHead(UUID runId, JsonNode job) {
        return "{\"schemaVersion\":\"1\",\"jobId\":\"" + job.get("jobId").asString() + "\",\"runId\":\"" + runId
                + "\",\"attempt\":1,\"deliveryCount\":0,";
    }

    private void publishResult(String exchange, String body, UUID runId) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setCorrelationId(runId.toString());
        rabbit.send(exchange, "result", new Message(body.getBytes(StandardCharsets.UTF_8), properties));
    }

    private JsonNode receiveJob(UUID runId, String queue, String capability, Duration window) {
        Instant deadline = Instant.now().plus(window);
        while (Instant.now().isBefore(deadline)) {
            Message message = rabbit.receive(queue, 200);
            if (message == null) {
                continue;
            }
            JsonNode job = JSON.readTree(message.getBody());
            if (runId.toString().equals(job.path("runId").asString())
                    && capability.equals(job.path("capability").asString())) {
                return job;
            }
        }
        return null;
    }

    private UUID uploadProductImage(UserView owner, String token) {
        ResponseEntity<UploadView> grant = post("/api/v1/uploads", token,
                Map.of("fileName", "product.png", "size", (long) ImageFixtures.png().length), UploadView.class);
        assertThat(grant.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID uploadId = grant.getBody().uploadId();
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(UPLOAD_BUCKET).key(owner.id() + "/" + uploadId).contentType("image/png"),
                    RequestBody.fromBytes(ImageFixtures.png()));
        }
        return uploadId;
    }

    private void putVideo(String key) {
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(MEDIA_BUCKET).key(key).contentType("video/mp4"),
                    RequestBody.fromBytes(new byte[] {0, 0, 0, 1}));
        }
    }

    record UploadView(UUID uploadId) {
    }
}

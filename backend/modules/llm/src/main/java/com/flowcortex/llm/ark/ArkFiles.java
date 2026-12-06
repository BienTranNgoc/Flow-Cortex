package com.flowcortex.llm.ark;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The BytePlus ModelArk Files API for videos too large to send inline: upload, wait until the file is
 * {@code active}, delete. A time-left supplier bounds every request the way the call's deadline does: empty
 * means no deadline, a value under one second means no request is started.
 * <p>
 * A delete never blocks an ending call: a file that cannot be deleted at once is recorded in the
 * {@link ArkFileLedger} and the sweep deletes it later. The key travels in the {@code Authorization} header
 * only; no log line and no exception message carries a file id, the key or the video.
 */
public class ArkFiles {

    /** Waits between polls; tests replace it so they do not sleep. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration wait) throws InterruptedException;
    }

    /** How a delete ended. {@code UNAVAILABLE} is a timeout, no connection, a 5xx or a 429. */
    public enum Delete {
        DELETED, REJECTED, UNAVAILABLE
    }

    /** How long Ark keeps an uploaded file before dropping it by itself. */
    public static final Duration RETENTION = Duration.ofSeconds(86_700);

    private static final Logger LOG = LoggerFactory.getLogger(ArkFiles.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Duration UPLOAD_TIMEOUT = Duration.ofSeconds(300);

    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);

    private static final Duration POLL_INTERVAL = Duration.ofSeconds(3);

    private static final Duration MIN_TIME_LEFT = Duration.ofSeconds(1);

    private static final int MAX_POLLS = 60;

    private static final int MAX_CAUSE_DEPTH = 5;

    private static final int NOT_FOUND = 404;

    private static final int TOO_MANY_REQUESTS = 429;

    private static final int SERVER_ERROR = 500;

    private enum Failure {
        NONE, INTERRUPTED, DEADLINE, IO
    }

    private record Reply(int status, byte[] body, Failure failure) {

        static Reply failed(Failure failure) {
            return new Reply(0, new byte[0], failure);
        }

        boolean ok() {
            return failure == Failure.NONE && status >= 200 && status < 300;
        }
    }

    private final ArkProperties properties;

    private final Function<Duration, RestClient> clientFor;

    private final ArkFileLedger ledger;

    private final Sleeper sleeper;

    private final Clock clock;

    /** @param clientFor the client whose every request gives up after the given read timeout */
    public ArkFiles(ArkProperties properties, Function<Duration, RestClient> clientFor, ArkFileLedger ledger,
            Sleeper sleeper, Clock clock) {
        this.properties = properties;
        this.clientFor = clientFor;
        this.ledger = ledger;
        this.sleeper = sleeper;
        this.clock = clock;
    }

    /**
     * Uploads the video and waits until Ark has prepared it; returns the file id. A file that fails or never
     * becomes {@code active} is deleted and the call throws {@link ArkFileFailure}. When the time left runs out
     * the call throws {@link ArkFileDeadline} after recording the uploaded file. When the calling thread is
     * interrupted the file is recorded without a delete and the call throws {@link IllegalStateException} with
     * the interrupt flag set.
     *
     * @param timeLeft the time left of the call, empty when it has no deadline
     */
    public String uploadAndWait(byte[] bytes, String mime, String model, double fps,
            Supplier<Optional<Duration>> timeLeft) {
        Optional<Duration> left = timeLeft.get();
        if (tooLittle(left)) {
            throw new ArkFileDeadline("No time left to upload the video to Ark");
        }
        Instant expireAt = clock.instant().plus(RETENTION);
        String filename = "video." + extension(mime);
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType(mime));
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        }, fileHeaders));
        form.add("purpose", "user_data");
        form.add("preprocess_configs[video][model]", model);
        form.add("preprocess_configs[video][fps]", BigDecimal.valueOf(fps).stripTrailingZeros().toPlainString());
        form.add("expire_at", String.valueOf(expireAt.getEpochSecond()));
        Reply upload = exchange(UPLOAD_TIMEOUT, left, http -> reply(http.post()
                .uri(properties.endpoint() + "/files")
                .header("Authorization", "Bearer " + properties.apiKey())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .accept(MediaType.APPLICATION_JSON)
                .body(form)));
        switch (upload.failure()) {
            case INTERRUPTED -> throw interrupted();
            case DEADLINE -> throw new ArkFileDeadline("The time ran out uploading the video to Ark");
            case IO -> throw new ArkFileFailure("The video could not be sent to Ark");
            default -> { }
        }
        JsonNode created = parse(upload.body());
        String fileId = created == null ? null : text(created.path("id"));
        if (!upload.ok() || fileId == null) {
            throw new ArkFileFailure("Ark did not accept the video upload, status " + upload.status());
        }
        waitUntilActive(fileId, expireAt, timeLeft);
        return fileId;
    }

    /**
     * Deletes the file; a file that cannot be deleted (a 404 counts as deleted) or whose delete would start with
     * under a second left is recorded for the sweep instead. Never throws for an Ark or ledger failure and
     * leaves the thread's interrupt flag as it found it.
     */
    public void deleteOrRecord(String fileId, Instant expireAt, Supplier<Optional<Duration>> timeLeft) {
        Optional<Duration> left = timeLeft.get();
        if (tooLittle(left) || delete(fileId, CALL_TIMEOUT, left) != Delete.DELETED) {
            record(fileId, expireAt);
        }
    }

    /** One DELETE bounded by {@code timeout}, for the sweep. */
    public Delete delete(String fileId, Duration timeout) {
        return delete(fileId, timeout, Optional.empty());
    }

    /** Records the file for the sweep without a request, for a call that is ending by interrupt or deadline. */
    public void record(String fileId, Instant expireAt) {
        try {
            ledger.record(fileId, expireAt);
        } catch (DataAccessException ex) {
            // The file stays on Ark until its own expiry; the failure is only logged, never the file id.
            LOG.warn("llm.ark_file.record_failed cause={}", ex.getClass().getSimpleName());
        }
    }

    private void waitUntilActive(String fileId, Instant expireAt, Supplier<Optional<Duration>> timeLeft) {
        for (int poll = 1;; poll++) {
            Optional<Duration> left = timeLeft.get();
            if (tooLittle(left)) {
                record(fileId, expireAt);
                throw new ArkFileDeadline("No time left to wait for the Ark file");
            }
            Reply reply = exchange(CALL_TIMEOUT, left, http -> reply(http.get()
                    .uri(properties.endpoint() + "/files/{id}", fileId)
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .accept(MediaType.APPLICATION_JSON)));
            switch (reply.failure()) {
                case INTERRUPTED -> {
                    record(fileId, expireAt);
                    throw interrupted();
                }
                case DEADLINE -> {
                    record(fileId, expireAt);
                    throw new ArkFileDeadline("The time ran out waiting for the Ark file");
                }
                case IO -> {
                    deleteOrRecord(fileId, expireAt, timeLeft);
                    throw new ArkFileFailure("Ark could not be reached while the video was prepared");
                }
                default -> { }
            }
            JsonNode file = reply.ok() ? parse(reply.body()) : null;
            String status = file == null ? null : text(file.path("status"));
            if ("active".equals(status)) {
                return;
            }
            if (status == null || "failed".equals(status) || poll == MAX_POLLS) {
                deleteOrRecord(fileId, expireAt, timeLeft);
                throw new ArkFileFailure(status == null ? "Ark could not report the state of the video"
                        : "Ark did not prepare the video: " + ("failed".equals(status) ? "failed" : "never active"));
            }
            Optional<Duration> beforeWait = timeLeft.get();
            if (beforeWait.isPresent() && beforeWait.get().compareTo(POLL_INTERVAL) < 0) {
                record(fileId, expireAt);
                throw new ArkFileDeadline("The wait for the Ark file is longer than the time left");
            }
            try {
                sleeper.sleep(POLL_INTERVAL);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                record(fileId, expireAt);
                throw interrupted();
            }
        }
    }

    private Delete delete(String fileId, Duration base, Optional<Duration> left) {
        Reply reply = exchange(base, left, http -> reply(http.delete()
                .uri(properties.endpoint() + "/files/{id}", fileId)
                .header("Authorization", "Bearer " + properties.apiKey())));
        if (reply.failure() != Failure.NONE) {
            return Delete.UNAVAILABLE;
        }
        if (reply.ok() || reply.status() == NOT_FOUND) {
            return Delete.DELETED;
        }
        return reply.status() >= SERVER_ERROR || reply.status() == TOO_MANY_REQUESTS ? Delete.UNAVAILABLE
                : Delete.REJECTED;
    }

    /** Sends one request on a client cut to the time left; a failure to send is a value, not an exception. */
    private Reply exchange(Duration base, Optional<Duration> left, Function<RestClient, Reply> request) {
        Duration limit = left.isPresent() && left.get().compareTo(base) < 0 ? left.get() : base;
        boolean cut = limit.compareTo(base) < 0;
        try {
            return request.apply(clientFor.apply(limit));
        } catch (RestClientException ex) {
            if (Thread.currentThread().isInterrupted()) {
                return Reply.failed(Failure.INTERRUPTED);
            }
            // Only the failure's class is kept: its text may carry the URL and so the file id.
            return Reply.failed(cut && timedOut(ex) ? Failure.DEADLINE : Failure.IO);
        }
    }

    private static Reply reply(RestClient.RequestHeadersSpec<?> request) {
        return request.exchange((req, response) -> new Reply(response.getStatusCode().value(),
                response.getBody().readAllBytes(), Failure.NONE));
    }

    private static boolean tooLittle(Optional<Duration> left) {
        return left.isPresent() && left.get().compareTo(MIN_TIME_LEFT) < 0;
    }

    private static IllegalStateException interrupted() {
        return new IllegalStateException("The thread was interrupted while an Ark file was in use");
    }

    private static boolean timedOut(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSE_DEPTH; depth++, cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static String extension(String mime) {
        return switch (mime) {
            case "video/quicktime" -> "mov";
            case "video/x-msvideo" -> "avi";
            default -> "mp4";
        };
    }

    private static JsonNode parse(byte[] body) {
        try {
            JsonNode root = JSON.readTree(body);
            return root.isObject() ? root : null;
        } catch (JacksonException ex) {
            return null;
        }
    }

    private static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }
}

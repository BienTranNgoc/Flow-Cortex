package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaDigest;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.VideoPassport;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.VideoPassportRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The passports of finished dub runs. What a passport shows is fixed when it is created; its link and QR code are
 * built on each read from the public address configured then.
 */
@Service
public class VideoPassports {

    private static final Logger LOG = LoggerFactory.getLogger(VideoPassports.class);
    private static final String COMPOSE_DUB = "compose_dub";
    private static final String NOT_FINISHED = "This run has no finished dubbed video yet.";
    private static final int CODE_BYTES = 16;
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{22}");
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private final com.fasterxml.jackson.databind.ObjectMapper segmentsReader =
            new com.fasterxml.jackson.databind.ObjectMapper();
    private final SecureRandom random = new SecureRandom();
    private final WorkflowRunRepository runs;
    private final RunStepRepository steps;
    private final VideoPassportRepository passports;
    private final MediaJobs mediaJobs;
    private final Clock clock;
    private final String publicUrl;

    VideoPassports(WorkflowRunRepository runs, RunStepRepository steps, VideoPassportRepository passports,
            MediaJobs mediaJobs, Clock clock, @Value("${flowcortex.app.public-url:}") String publicUrl) {
        this.runs = runs;
        this.steps = steps;
        this.passports = passports;
        this.mediaJobs = mediaJobs;
        this.clock = clock;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
    }

    /** What the owner manages; {@code url} and {@code qr} are {@code null} while no public address is configured. */
    public record OwnerPassport(String code, String url, String qr, boolean enabled, boolean showLines,
            Instant createdAt) {
    }

    /** What the public page may show; {@code snapshot.script().lines()} only while {@code showLines}. */
    public record OpenPassport(PassportSnapshot snapshot, String sha256, long bytes, boolean showLines) {
    }

    /** The stored part of a passport that never changes. */
    public record PassportSnapshot(PassportLines script, String voice, long durationMs, Instant exportedAt) {
    }

    /**
     * The run's passport, created if it has none; an existing one keeps its settings. Not {@code @Transactional}:
     * no database transaction waits while the exported file is read.
     * @throws NotFoundException if the run doesn't exist or isn't the caller's
     * @throws ConflictException if the run has no finished dubbed video, or its file is gone
     */
    public OwnerPassport create(UUID currentUserId, UUID runId, boolean showLines) {
        WorkflowRun run = ownRun(currentUserId, runId);
        Optional<VideoPassport> existing = passports.findByRunId(runId);
        if (existing.isPresent()) {
            return ownerView(existing.get());
        }
        if (run.getStatus() != RunStatus.COMPLETED) {
            throw new ConflictException(NOT_FINISHED);
        }
        List<RunStep> runSteps = steps.findByRunIdOrderByStepOrderAsc(runId);
        RunStep draft = completed(runSteps, TranslateStepExecutor.TYPE);
        RunStep approval = completed(runSteps, KnownStepTypes.APPROVAL_CHECKPOINT);
        RunStep voice = completed(runSteps, TtsStepExecutor.TYPE);
        RunStep export = completed(runSteps, COMPOSE_DUB);
        StoredOutput video = exportedVideo(export);

        RunOptions options = run.getOptions() == null ? RunOptions.DEFAULTS
                : MAPPER.readValue(run.getOptions(), RunOptions.class);
        PassportSnapshot snapshot = new PassportSnapshot(
                PassportLines.of(segmentsReader, draft.getOutput(), approval.getOutput(), voice.getOutput(),
                        options.sales() != null),
                options.voice(), MAPPER.readTree(export.getOutput()).required("durationMs").longValue(),
                export.getFinishedAt());
        MediaDigest file = digest(video);

        int created = passports.insertIfAbsent(new VideoPassport(UUID.randomUUID(), runId, newCode(),
                MAPPER.writeValueAsString(snapshot), file.sha256(), file.bytes(), showLines, Instant.now(clock)));
        LOG.info("Video passport: outcome={} runId={}", created == 1 ? "created" : "already_created", runId);
        return get(currentUserId, runId);
    }

    /** @throws NotFoundException if the run doesn't exist, isn't the caller's or has no passport */
    public OwnerPassport get(UUID currentUserId, UUID runId) {
        return ownerView(ownPassport(currentUserId, runId));
    }

    /**
     * Changes the settings given; {@code null} leaves one as it is.
     * @throws NotFoundException if the run doesn't exist, isn't the caller's or has no passport
     */
    @Transactional
    public OwnerPassport change(UUID currentUserId, UUID runId, Boolean showLines, Boolean enabled) {
        VideoPassport passport = ownPassport(currentUserId, runId);
        if (showLines != null) {
            passport.setShowLines(showLines);
        }
        if (enabled != null) {
            passport.setEnabled(enabled);
        }
        return ownerView(passport);
    }

    /**
     * The passport anyone holding {@code code} may read.
     * @throws NotFoundException if there is none, or {@code code} is malformed
     * @throws ResponseStatusException 410 while its owner has it switched off
     */
    public OpenPassport open(String code) {
        VideoPassport passport = Optional.of(code).filter(CODE.asMatchPredicate()).flatMap(passports::findByCode)
                .orElseThrow(() -> new NotFoundException("Passport not found"));
        if (!passport.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.GONE, "This passport is not open at the moment");
        }
        return new OpenPassport(MAPPER.readValue(passport.getSnapshot(), PassportSnapshot.class),
                passport.getSha256(), passport.getBytes(), passport.isShowLines());
    }

    private WorkflowRun ownRun(UUID currentUserId, UUID runId) {
        return runs.findByIdAndOwnerId(runId, currentUserId)
                .orElseThrow(() -> new NotFoundException("Workflow run not found: " + runId));
    }

    private VideoPassport ownPassport(UUID currentUserId, UUID runId) {
        ownRun(currentUserId, runId);
        return passports.findByRunId(runId)
                .orElseThrow(() -> new NotFoundException("This run has no passport"));
    }

    private OwnerPassport ownerView(VideoPassport passport) {
        String url = publicUrl.isBlank() ? null : publicUrl + "/p/" + passport.getCode();
        return new OwnerPassport(passport.getCode(), url, url == null ? null : PassportQr.dataUrl(url),
                passport.isEnabled(), passport.isShowLines(), passport.getCreatedAt());
    }

    private static RunStep completed(List<RunStep> runSteps, String type) {
        return runSteps.stream()
                .filter(step -> type.equals(step.getType()) && step.getStatus() == RunStepStatus.COMPLETED)
                .findFirst()
                .orElseThrow(() -> new ConflictException(NOT_FINISHED));
    }

    /** The video the download button serves, found under the same two conditions. */
    private StoredOutput exportedVideo(RunStep export) {
        StoredOutput[] outputs = export.getOutputs() == null ? new StoredOutput[0]
                : MAPPER.readValue(export.getOutputs(), StoredOutput[].class);
        return Arrays.stream(outputs)
                .filter(output -> "video/mp4".equals(output.mime()) && mediaJobs.isDownloadable(output.bucket())
                        && MediaJob.isBelow(MediaJob.outputPrefix(export.getRunId(), export.getStepOrder()),
                                output.objectKey()))
                .findFirst()
                .orElseThrow(() -> new ConflictException(NOT_FINISHED));
    }

    private MediaDigest digest(StoredOutput video) {
        try {
            return mediaJobs.digest(video.bucket(), video.objectKey())
                    .orElseThrow(() -> new ConflictException("The exported file is no longer available."));
        } catch (MediaStoreUnavailableException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The exported file can't be read right now. Try again in a few minutes.", e);
        }
    }

    private String newCode() {
        byte[] bytes = new byte[CODE_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Where the export is stored; this never leaves the server. */
    private record StoredOutput(String bucket, String objectKey, String mime) {
    }
}

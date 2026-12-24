package com.flowcortex.media.application;

import static com.flowcortex.media.EnglishBundle.english;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.KeptImage;
import com.flowcortex.media.api.MediaCapability;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaLimits;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.RunInputsBound;
import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.media.api.StoredContentMedia;
import com.flowcortex.media.api.StoredDriveFile;
import com.flowcortex.media.api.provider.ProviderJob;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.media.infrastructure.S3MediaStore;
import com.flowcortex.media.infrastructure.MediaAssetBindingRepository;
import com.flowcortex.media.infrastructure.MediaAssetRepository;
import com.flowcortex.media.domain.MediaAsset;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.space.api.PersonalSpaces;
import jakarta.validation.ConstraintViolationException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * Runs {@link MediaJobsImpl} in a small Spring context — real Bean Validation, real property
 * binding under {@code flowcortex.media}, a real transactional proxy — and captures the events it
 * publishes.
 */
@ExtendWith(OutputCaptureExtension.class)
class MediaJobsImplTest {

    private static final UUID SPACE_ID = UUID.randomUUID();
    private static final UUID OWNER_ID = UUID.randomUUID();
    private static final String SIZE_SENTENCE =
            "Files of this type must be at most 500 MB. Accepted: .mp4, .mov, .webm, .mkv.";
    private static final String AUDIO_SIZE_SENTENCE =
            "Files of this type must be at most 100 MB. Accepted: .mp3, .wav, .m4a.";
    private static final String IMAGE_SIZE_SENTENCE =
            "Files of this type must be at most 10 MB. Accepted: .jpg, .jpeg, .png, .webp.";
    private static final byte[] MP4_PREFIX = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
    private static final byte[] PNG_PREFIX = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_PREFIX = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F'};
    private static final byte[] WEBP_PREFIX = {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8',
        ' '};
    private static final String TYPE_SENTENCE =
            "This file type can't be checked yet. Use .mp4, .mov, .webm, .mkv, .m4a, .mp3, .wav, .jpg, .jpeg, .png, "
                    + ".webp, .pdf, .docx or .xlsx.";
    private static final String MEDIA_TYPE_SENTENCE =
            "This file type can't be checked yet. Use .mp4, .mov, .webm, .mkv, .m4a, .mp3 or .wav.";

    private static final String[] VALID_PROPERTIES = {
        "flowcortex.media.enabled=true",
        "flowcortex.media.queue-timeout=30m",
        "flowcortex.media.max-runtime.probe=5m",
        "flowcortex.media.max-runtime.extract_audio=10m",
        "flowcortex.media.max-runtime.align_audio=10m",
        "flowcortex.media.max-runtime.render_video=10m",
        "flowcortex.media.max-runtime.separate_audio=15m",
        "flowcortex.media.max-runtime.fetch_video=10m",
        "flowcortex.media.max-runtime.compose_dub=15m",
        "flowcortex.media.max-runtime.inspect=10m",
        "flowcortex.media.max-runtime.contact_sheet=10m",
        "flowcortex.media.max-runtime.detect_shots=10m",
        "flowcortex.media.max-runtime.still=15m",
        "flowcortex.media.max-runtime.flip=15m",
        "flowcortex.media.max-runtime.reframe=15m",
        "flowcortex.media.max-runtime.derive=15m",
        "flowcortex.media.max-runtime.grade_match=15m",
        "flowcortex.media.max-runtime.concat_video=15m",
        "flowcortex.media.max-runtime.caption_burn=15m",
        "flowcortex.media.max-runtime.clean_overlay=10m",
        "flowcortex.media.max-runtime.transcribe=5m",
        "flowcortex.media.max-runtime.compose_sales_dub=10m",
        "flowcortex.media.consumer-timeout=20m",
        "flowcortex.media.provider-max-runtime=2m",
        "flowcortex.media.provider-queue-timeout=5m",
        "flowcortex.media.provider-video-max-runtime=10m",
        "flowcortex.media.provider-video-queue-timeout=15m",
        "flowcortex.media.presign-ttl=15m",
        "flowcortex.media.upload.max-video-bytes=524288000",
        "flowcortex.media.upload.max-audio-bytes=104857600",
        "flowcortex.media.upload.max-image-bytes=10485760",
        "flowcortex.media.upload.content-check.enabled=true",
        "flowcortex.media.upload.extensions=mp4,MOV,webm,mkv,m4a,mp3,wav",
        "flowcortex.media.upload.product-image-extensions=jpg,jpeg,png,webp",
        "flowcortex.media.upload.url-ttl=15m",
        "flowcortex.media.s3.endpoint=",
        "flowcortex.media.s3.public-endpoint=",
        "flowcortex.media.s3.region=us-east-1",
        "flowcortex.media.s3.path-style=true",
        "flowcortex.media.s3.upload-bucket=flowcortex-uploads",
        "flowcortex.media.s3.bucket=flowcortex-media",
        "flowcortex.media.s3.access-key=backend-key",
        "flowcortex.media.s3.secret-key=backend-secret-value",
        "flowcortex.media.s3.api-call-timeout=5s",
        "flowcortex.media.s3.api-call-attempt-timeout=2s",
        "flowcortex.media.s3.copy-timeout=2m",
    };

    /** The eleven video-ops keys at 5 m, for startup cases that pin every run limit to 5 m. */
    private static final String[] VIDEO_OPS_AT_5M = {
        "flowcortex.media.max-runtime.inspect=5m",
        "flowcortex.media.max-runtime.contact_sheet=5m",
        "flowcortex.media.max-runtime.detect_shots=5m",
        "flowcortex.media.max-runtime.still=5m",
        "flowcortex.media.max-runtime.flip=5m",
        "flowcortex.media.max-runtime.reframe=5m",
        "flowcortex.media.max-runtime.derive=5m",
        "flowcortex.media.max-runtime.grade_match=5m",
        "flowcortex.media.max-runtime.concat_video=5m",
        "flowcortex.media.max-runtime.caption_burn=5m",
        "flowcortex.media.max-runtime.clean_overlay=5m",
        "flowcortex.media.max-runtime.transcribe=5m",
        "flowcortex.media.max-runtime.compose_sales_dub=5m",
    };

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
            .withUserConfiguration(TestConfig.class, MediaConfig.class, MediaJobsImpl.class)
            .withPropertyValues(VALID_PROPERTIES);

    private static MediaJob job(MediaCapability capability) {
        UUID runId = UUID.randomUUID();
        return new MediaJob("1", UUID.randomUUID(), runId, runId, 1, capability,
                List.of(new MediaJobInput("source", "flowcortex-uploads", "u-1/up-1")),
                Map.of(), "runs/" + runId + "/steps/1/", 1, 300, 524_288_000L, Instant.now());
    }

    @Test
    void jobWithoutCapabilityIsRefusedAndNothingIsPublished() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.enqueue(job(null))))
                    .isInstanceOf(ConstraintViolationException.class)
                    .hasMessageContaining("capability");
            assertThat(context.getBean(EventCapture.class).events).isEmpty();
        });
    }

    @Test
    void validJobPublishesExactlyOneMediaJobRequestedInsideTheCallersTransaction() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            MediaJob job = job(MediaCapability.PROBE);

            tx.executeWithoutResult(status -> jobs.enqueue(job));

            EventCapture capture = context.getBean(EventCapture.class);
            assertThat(capture.events).containsExactly(new MediaJobRequested(job));
            assertThat(capture.publishedInTransaction).containsExactly(true);
        });
    }

    @Test
    void enqueueOutsideATransactionIsRefusedAndNothingIsPublished() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThatThrownBy(() -> jobs.enqueue(job(MediaCapability.PROBE)))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThat(context.getBean(EventCapture.class).events).isEmpty();
        });
    }

    private static ProviderJob providerJob(String capability, Map<String, Object> params) {
        UUID runId = UUID.randomUUID();
        return new ProviderJob("1", UUID.randomUUID(), runId, runId, 1, capability, params,
                List.of(), "runs/" + runId + "/steps/1/attempts/1/", 1, 120, Instant.now());
    }

    private static Map<String, Object> scriptParams(Map<String, Object> payload) {
        return Map.of("profile", "product_ad_v1", "payload", payload);
    }

    @Test
    void validProviderJobPublishesExactlyOneProviderJobRequested() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            ProviderJob job = providerJob("generate_script", scriptParams(Map.of(
                    "productName", "Máy lọc nước", "description", "Lọc sạch", "cta", "Mua ngay")));

            tx.executeWithoutResult(status -> jobs.enqueueProvider(job));

            EventCapture capture = context.getBean(EventCapture.class);
            assertThat(capture.providerEvents).containsExactly(new ProviderJobRequested(job));
        });
    }

    @Test
    void providerJobWhosePayloadBreaksItsContractIsRefusedAndNothingIsPublished() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.enqueueProvider(
                    providerJob("generate_script", scriptParams(Map.of(
                            "productName", "x".repeat(201), "description", "Lọc sạch", "cta", "Mua ngay"))))))
                    .isInstanceOf(ConstraintViolationException.class);
            assertThat(context.getBean(EventCapture.class).providerEvents).isEmpty();
        });
    }

    @Test
    void speechProviderJobWhosePayloadHasNoScriptIsRefused() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.enqueueProvider(
                    providerJob("generate_speech", Map.of("profile", "vi_voice_v1", "payload", Map.of())))))
                    .isInstanceOf(ConstraintViolationException.class);
            assertThat(context.getBean(EventCapture.class).providerEvents).isEmpty();
        });
    }

    @Test
    void providerJobWithAnOutputPrefixThatIsNotAttemptScopedIsRefused() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID runId = UUID.randomUUID();
            ProviderJob legacy = new ProviderJob("1", UUID.randomUUID(), runId, runId, 1, "generate_script",
                    scriptParams(Map.of("productName", "Máy lọc nước", "description", "Lọc sạch", "cta", "Mua ngay")),
                    List.of(), "runs/" + runId + "/steps/1/", 1, 120, Instant.now());

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.enqueueProvider(legacy)))
                    .isInstanceOf(ConstraintViolationException.class)
                    .hasMessageContaining("outputPrefix");
            assertThat(context.getBean(EventCapture.class).providerEvents).isEmpty();
        });
    }

    @Test
    void providerJobWhoseProfileIsMissingOrBelongsToAnotherCapabilityIsRefused() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            Map<String, Object> payload = Map.of("script", "Mua máy lọc nước ngay hôm nay");

            for (Map<String, Object> params : List.<Map<String, Object>>of(
                    Map.of("payload", payload),
                    Map.of("profile", "product_ad_v1", "payload", payload))) {
                assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.enqueueProvider(
                        providerJob("generate_speech", params))))
                        .as(params.toString())
                        .isInstanceOf(ConstraintViolationException.class)
                        .hasMessageContaining("profile");
            }
            assertThat(context.getBean(EventCapture.class).providerEvents).isEmpty();
        });
    }

    @Test
    void providerJobWithAnUnknownParamsKeyIsRefused() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.enqueueProvider(
                    providerJob("generate_speech", Map.of("profile", "vi_voice_v1",
                            "payload", Map.of("script", "Mua ngay"), "voice", "alloy")))))
                    .isInstanceOf(ConstraintViolationException.class)
                    .hasMessageContaining("voice");
            assertThat(context.getBean(EventCapture.class).providerEvents).isEmpty();
        });
    }

    @Test
    void isEnabledMirrorsTheProperty() {
        runner.run(context -> assertThat(context.getBean(MediaJobs.class).isEnabled()).isTrue());
        runner.withPropertyValues("flowcortex.media.enabled=false")
                .run(context -> assertThat(context.getBean(MediaJobs.class).isEnabled()).isFalse());
    }

    @Test
    void acceptedOutputsAreRegisteredWithAttemptProvenance() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            MediaAssetRepository repository = context.getBean(MediaAssetRepository.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID ownerId = UUID.randomUUID();
            UUID runId = UUID.randomUUID();
            UUID stepId = UUID.randomUUID();
            MediaOutput output = new MediaOutput("video", "flowcortex-media",
                    "runs/" + runId + "/steps/4/attempts/3/video.mp4", "video/mp4", 42L, null);

            tx.executeWithoutResult(status -> jobs.registerOutputs(ownerId, runId, stepId, 4, (short) 3,
                    List.of(output)));

            org.mockito.ArgumentCaptor<Iterable<MediaAsset>> saved = org.mockito.ArgumentCaptor.forClass(Iterable.class);
            verify(repository).saveAll(saved.capture());
            MediaAsset asset = saved.getValue().iterator().next();
            assertThat(asset.getOwnerId()).isEqualTo(ownerId);
            assertThat(asset.getSourceRunStepId()).isEqualTo(stepId);
            assertThat(asset.getSourceAttempt()).isEqualTo((short) 3);
            assertThat(asset.getObjectKey()).isEqualTo(output.objectKey());
        });
    }

    @Test
    void bindingCopiesEachUploadIntoTheMediaBucketAndBindsTheCopy() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaAssetBindingRepository bindings = context.getBean(MediaAssetBindingRepository.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID runId = UUID.randomUUID();
            List<MediaAssetInput> uploads = List.of(
                    new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("image_1", "uploads", "a")),
                    new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("image_2", "uploads", "b")));
            uploads.forEach(upload -> givenImage(context, upload.assetId(), "image/png", 16L));
            when(store.read(eq("uploads"), anyString(), anyInt())).thenReturn(png(40, 30));
            when(store.readPrefix(eq("flowcortex-media"), anyString(), eq(16))).thenReturn(Optional.of(PNG_PREFIX));

            List<MediaAssetInput> copies = jobs.copyRunInputs(runId, uploads);
            tx.executeWithoutResult(status -> jobs.bindRunInputs(runId, copies));

            assertThat(copies).extracting(MediaAssetInput::input)
                    .containsExactly(
                            new MediaJobInput("image_1", "flowcortex-media",
                                    "runs/" + runId + "/inputs/image_1"),
                            new MediaJobInput("image_2", "flowcortex-media",
                                    "runs/" + runId + "/inputs/image_2"));
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store, bindings);
            order.verify(store).read("uploads", "a", 10_485_760);
            order.verify(store).put("flowcortex-media", "runs/" + runId + "/inputs/image_1", "image/png",
                    png(40, 30), "run-input");
            order.verify(store).readPrefix("flowcortex-media", "runs/" + runId + "/inputs/image_1", 16);
            order.verify(store).read("uploads", "b", 10_485_760);
            order.verify(store).put("flowcortex-media", "runs/" + runId + "/inputs/image_2", "image/png",
                    png(40, 30), "run-input");
            order.verify(store).readPrefix("flowcortex-media", "runs/" + runId + "/inputs/image_2", 16);
            order.verify(bindings).saveAll(any());
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString());
            verify(store, never()).readPrefix(eq("uploads"), anyString(), anyInt());
        });
    }

    @Test
    void bindingPublishesRunInputsBoundWithTheRunAndItsOwnerOnce() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID runId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            givenRegistered(context, uploadId, "video");
            List<MediaAssetInput> copy = List.of(new MediaAssetInput(uploadId,
                    new MediaJobInput("media", "flowcortex-media", "runs/" + runId + "/inputs/media")));

            tx.executeWithoutResult(status -> jobs.bindRunInputs(runId, copy));

            assertThat(context.getBean(EventCapture.class).inputsBound)
                    .containsExactly(new RunInputsBound(runId, OWNER_ID));
        });
    }

    @Test
    void bindingUploadsOfTwoOwnersIsRefusedAndNothingIsPublished() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID runId = UUID.randomUUID();
            UUID mine = UUID.randomUUID();
            UUID theirs = UUID.randomUUID();
            givenRegistered(context, mine, "video");
            when(context.getBean(MediaAssetRepository.class).findById(theirs)).thenReturn(Optional.of(new MediaAsset(
                    theirs, UUID.randomUUID(), SPACE_ID, "image", "flowcortex-uploads", "o/" + theirs, "image/png",
                    16L, null, Instant.now())));
            List<MediaAssetInput> copies = List.of(
                    new MediaAssetInput(mine, new MediaJobInput("a", "flowcortex-media", "runs/" + runId + "/inputs/a")),
                    new MediaAssetInput(theirs, new MediaJobInput("b", "flowcortex-media", "runs/" + runId + "/inputs/b")));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.bindRunInputs(runId, copies)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(context.getBean(EventCapture.class).inputsBound).isEmpty();
        });
    }

    @Test
    void theCopyAndItsContentCheckRunWithNoTransactionOpenAndRefuseToJoinOne() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID assetId = UUID.randomUUID();
            UUID runId = UUID.randomUUID();
            givenRegistered(context, assetId, "video");
            List<Boolean> inTransaction = new ArrayList<>();
            org.mockito.Mockito.doAnswer(call -> inTransaction.add(
                    TransactionSynchronizationManager.isActualTransactionActive()))
                    .when(store).copy(anyString(), anyString(), anyString(), anyString());
            when(store.readPrefix(anyString(), anyString(), anyInt())).thenAnswer(call -> {
                inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
                return Optional.of(MP4_PREFIX);
            });
            List<MediaAssetInput> upload = List.of(
                    new MediaAssetInput(assetId, new MediaJobInput("media", "flowcortex-uploads", "o/u")));

            jobs.copyRunInputs(runId, upload);

            assertThat(inTransaction).containsExactly(false, false);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.copyRunInputs(runId, upload)))
                    .isInstanceOf(IllegalTransactionStateException.class);
            verify(store, org.mockito.Mockito.times(1)).copy(anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void onlyACopyUnderTheRunsOwnInputsCanBeBoundAndOnlyInsideTheCallersTransaction() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            MediaAssetBindingRepository bindings = context.getBean(MediaAssetBindingRepository.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID runId = UUID.randomUUID();
            UUID assetId = UUID.randomUUID();
            List<MediaAssetInput> copy = List.of(new MediaAssetInput(assetId,
                    new MediaJobInput("media", "flowcortex-media", "runs/" + runId + "/inputs/media")));

            assertThatThrownBy(() -> jobs.bindRunInputs(runId, copy))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.bindRunInputs(runId, List.of(
                    new MediaAssetInput(assetId, new MediaJobInput("media", "flowcortex-uploads", "o/u"))))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.bindRunInputs(UUID.randomUUID(), copy)))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(bindings, never()).saveAll(any());
        });
    }

    @Test
    void aSingleUploadIsCopiedUnderTheRunAndTheCopyIsWhatIsSniffedAndBound() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            UUID runId = UUID.randomUUID();
            String copyKey = "runs/" + runId + "/inputs/media";
            when(store.head("flowcortex-uploads", ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "video/mp4")));
            when(store.readPrefix("flowcortex-media", copyKey, 16)).thenReturn(Optional.of(MP4_PREFIX));

            MediaAssetInput upload = jobs.resolveUpload(ownerId, uploadId);
            givenRegistered(context, uploadId, "video");
            List<MediaAssetInput> copies = jobs.copyRunInputs(runId, List.of(upload));
            tx.executeWithoutResult(status -> jobs.bindRunInputs(runId, copies));

            assertThat(copies).extracting(MediaAssetInput::input)
                    .containsExactly(new MediaJobInput("media", "flowcortex-media", copyKey));
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store);
            order.verify(store).copy("flowcortex-uploads", ownerId + "/" + uploadId, "flowcortex-media", copyKey);
            order.verify(store).readPrefix("flowcortex-media", copyKey, 16);
            verify(store, never()).readPrefix(eq("flowcortex-uploads"), anyString(), anyInt());
            verify(context.getBean(MediaAssetBindingRepository.class)).saveAll(any());
        });
    }

    @Test
    void aCopyWhoseContentIsNotItsKindIsRefusedOnTheUploadFieldAndNothingIsBound() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            UUID runId = UUID.randomUUID();
            givenRegistered(context, assetId, "video");
            when(store.readPrefix("flowcortex-media", "runs/" + runId + "/inputs/media", 16))
                    .thenReturn(Optional.of("my meeting notes".getBytes()));

            assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(
                    new MediaAssetInput(assetId, new MediaJobInput("media", "flowcortex-uploads", "o/u")))))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail()))
                                .isEqualTo("This file isn't a valid video file. Accepted: .mp4, .mov, .webm, .mkv.");
                    });
            verify(context.getBean(MediaAssetBindingRepository.class), never()).saveAll(any());
        });
    }

    @Test
    void aSingleUploadGoneBeforeItsCopyIsRefusedOnTheUploadField() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID runId = UUID.randomUUID();
            UUID video = UUID.randomUUID();
            UUID image = UUID.randomUUID();
            givenRegistered(context, video, "video");
            givenImage(context, image, "image/png", 16L);
            doThrow(new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again")))
                    .when(store).copy(anyString(), anyString(), anyString(), anyString());
            doThrow(new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again")))
                    .when(store).read(anyString(), anyString(), anyInt());

            assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(
                    new MediaAssetInput(video, new MediaJobInput("media", "flowcortex-uploads", "o/u")))))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo("Upload the file again");
                    });
            assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(
                    new MediaAssetInput(image, new MediaJobInput("image_1", "flowcortex-uploads", "o/i")))))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.field()).isEqualTo("uploadIds"));
        });
    }

    @Test
    void copyStepOutputsMapsEachKeyUnderTheNewRunsFirstAttempt() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID from = UUID.randomUUID();
            UUID to = UUID.randomUUID();
            Map<String, Object> meta = Map.of("duration", 4);
            List<MediaOutput> outputs = List.of(
                    new MediaOutput("video", "flowcortex-media", "runs/" + from + "/steps/2/attempts/3/video.mp4",
                            "video/mp4", 42L, meta),
                    new MediaOutput("clip", "flowcortex-media", "runs/" + from + "/steps/2/clip.mp4",
                            "video/mp4", 7L, null));

            List<MediaOutput> copies = jobs.copyStepOutputs(from, to, 2, outputs);

            assertThat(copies).containsExactly(
                    new MediaOutput("video", "flowcortex-media", "runs/" + to + "/steps/2/attempts/1/video.mp4",
                            "video/mp4", 42L, meta),
                    new MediaOutput("clip", "flowcortex-media", "runs/" + to + "/steps/2/attempts/1/clip.mp4",
                            "video/mp4", 7L, null));
            verify(store).copyWithoutTags("flowcortex-media", "runs/" + from + "/steps/2/attempts/3/video.mp4",
                    "flowcortex-media", "runs/" + to + "/steps/2/attempts/1/video.mp4");
            verify(store).copyWithoutTags("flowcortex-media", "runs/" + from + "/steps/2/clip.mp4",
                    "flowcortex-media", "runs/" + to + "/steps/2/attempts/1/clip.mp4");
        });
    }

    @Test
    void copyStepOutputsRefusesAKeyOutsideTheSourceStep() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID from = UUID.randomUUID();
            UUID to = UUID.randomUUID();
            MediaOutput inside = new MediaOutput("a", "flowcortex-media", "runs/" + from + "/steps/2/a.mp4",
                    "video/mp4", 1L, null);

            for (String key : List.of("runs/" + UUID.randomUUID() + "/steps/2/b.mp4",
                    "runs/" + from + "/steps/3/b.mp4", "runs/" + from + "/steps/2/../3/b.mp4",
                    "runs/" + from + "/steps/2/")) {
                assertThatThrownBy(() -> jobs.copyStepOutputs(from, to, 2, List.of(inside,
                        new MediaOutput("b", "flowcortex-media", key, "video/mp4", 1L, null))))
                        .as(key)
                        .isInstanceOf(IllegalArgumentException.class);
            }
            verify(store, never()).copyWithoutTags(anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void runInputsStoredIsFalseWhenABoundCopyIsGone() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaAssetBindingRepository bindings = context.getBean(MediaAssetBindingRepository.class);
            UUID runId = UUID.randomUUID();
            when(bindings.findByRunIdOrderByPositionAsc(runId)).thenReturn(List.of(
                    new com.flowcortex.media.domain.MediaAssetBinding(runId, "image_1", UUID.randomUUID(),
                            (short) 0, Instant.now()),
                    new com.flowcortex.media.domain.MediaAssetBinding(runId, "image_2", UUID.randomUUID(),
                            (short) 1, Instant.now())));
            String key1 = "runs/" + runId + "/inputs/image_1";
            String key2 = "runs/" + runId + "/inputs/image_2";
            when(store.head("flowcortex-media", key1)).thenReturn(Optional.of(new S3MediaStore.StoredObject(1, "x")));
            when(store.head("flowcortex-media", key2)).thenReturn(Optional.empty());

            assertThat(jobs.runInputsStored(runId)).isFalse();

            when(store.head("flowcortex-media", key2)).thenReturn(Optional.of(new S3MediaStore.StoredObject(1, "x")));
            assertThat(jobs.runInputsStored(runId)).isTrue();
            assertThat(jobs.runInputsStored(UUID.randomUUID())).isTrue();
        });
    }

    private static void givenRegistered(org.springframework.context.ApplicationContext context, UUID assetId,
            String kind) {
        when(context.getBean(MediaAssetRepository.class).findById(assetId)).thenReturn(Optional.of(new MediaAsset(
                assetId, OWNER_ID, SPACE_ID, kind, "flowcortex-uploads", "o/" + assetId, kind + "/x", 16L, null,
                Instant.now())));
    }

    private static void givenImage(org.springframework.context.ApplicationContext context, UUID assetId,
            String mimeType, long bytes) {
        when(context.getBean(MediaAssetRepository.class).findById(assetId)).thenReturn(Optional.of(new MediaAsset(
                assetId, OWNER_ID, SPACE_ID, MediaProperties.Upload.kindOf(mimeType), "flowcortex-uploads",
                "o/" + assetId, mimeType, bytes, null, Instant.now())));
    }

    private static byte[] join(byte[]... parts) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    private static byte[] be(long value, int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[length - 1 - i] = (byte) (value >> (8 * i));
        }
        return bytes;
    }

    private static byte[] pngChunk(String type, byte[] data) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(type.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        crc.update(data);
        return join(be(data.length, 4), type.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), data,
                be(crc.getValue(), 4));
    }

    private static byte[] pngWithText(long width, long height, String text) {
        return join(PNG_PREFIX, pngChunk("IHDR", join(be(width, 4), be(height, 4), new byte[] {8, 2, 0, 0, 0})),
                pngChunk("tEXt", ("Comment\0" + text).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)),
                pngChunk("IDAT", new byte[] {1, 2, 3}), pngChunk("IEND", new byte[0]));
    }

    private static byte[] png(long width, long height) {
        return join(PNG_PREFIX, pngChunk("IHDR", join(be(width, 4), be(height, 4), new byte[] {8, 2, 0, 0, 0})),
                pngChunk("IDAT", new byte[] {1, 2, 3}), pngChunk("IEND", new byte[0]));
    }

    private static byte[] jpeg(int width, int height) {
        byte[] sof = join(new byte[] {(byte) 0xFF, (byte) 0xC0}, be(11, 2), new byte[] {8}, be(height, 2),
                be(width, 2), new byte[] {1, 1, 0x11, 0});
        byte[] sos = join(new byte[] {(byte) 0xFF, (byte) 0xDA}, be(8, 2), new byte[] {1, 1, 0, 0, 63, 0},
                new byte[] {0x12, 0x34});
        return join(new byte[] {(byte) 0xFF, (byte) 0xD8}, sof, sos, new byte[] {(byte) 0xFF, (byte) 0xD9});
    }

    private static void givenUploadBytes(org.springframework.context.ApplicationContext context, String key,
            byte[] bytes) {
        when(context.getBean(S3MediaStore.class).read(eq("flowcortex-uploads"), eq(key), anyInt()))
                .thenReturn(bytes);
    }

    private static MediaAssetInput upload(UUID assetId, String bindingKey) {
        return new MediaAssetInput(assetId, new MediaJobInput(bindingKey, "flowcortex-uploads", "o/" + assetId));
    }

    private static byte[] webp(int width, int height) {
        long bits = (width - 1) | ((long) (height - 1) << 14);
        byte[] chunk = join("VP8L".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), le(8, 4),
                new byte[] {0x2F}, le(bits, 4), new byte[] {1, 2, 3});
        return join("RIFF".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), le(chunk.length + 4L, 4),
                "WEBP".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), chunk);
    }

    private static byte[] le(long value, int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (value >> (8 * i));
        }
        return bytes;
    }

    @Test
    void keptAttachmentsAreReadAndWrittenUnderThePrefixPendingThenSniffedThenKept() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            givenImage(context, first, "image/png", 819_200L);
            givenImage(context, second, "image/webp", 2048L);
            givenUploadBytes(context, "o/" + first, png(40, 30));
            givenUploadBytes(context, "o/" + second, webp(40, 30));
            String prefix = "support/" + UUID.randomUUID() + "/" + UUID.randomUUID();
            when(store.readPrefix("flowcortex-media", prefix + "/1", 16)).thenReturn(Optional.of(PNG_PREFIX));
            when(store.readPrefix("flowcortex-media", prefix + "/2", 16)).thenReturn(Optional.of(WEBP_PREFIX));

            List<StoredAttachment> kept = jobs.keepAttachments(prefix,
                    List.of(upload(first, "image_1"), upload(second, "image_2")), 5L * 1024 * 1024);

            assertThat(kept).containsExactly(
                    new StoredAttachment("flowcortex-media", prefix + "/1", "image/png", png(40, 30).length),
                    new StoredAttachment("flowcortex-media", prefix + "/2", "image/webp", webp(40, 30).length));
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store);
            order.verify(store).read("flowcortex-uploads", "o/" + first, 5 * 1024 * 1024);
            order.verify(store).put("flowcortex-media", prefix + "/1", "image/png", png(40, 30), "support-pending");
            order.verify(store).readPrefix("flowcortex-media", prefix + "/1", 16);
            order.verify(store).read("flowcortex-uploads", "o/" + second, 5 * 1024 * 1024);
            order.verify(store).put("flowcortex-media", prefix + "/2", "image/webp", webp(40, 30),
                    "support-pending");
            order.verify(store).readPrefix("flowcortex-media", prefix + "/2", 16);
            order.verify(store).retag("flowcortex-media", prefix + "/1", "support-attachment");
            order.verify(store).retag("flowcortex-media", prefix + "/2", "support-attachment");
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
            verify(store, never()).readPrefix(eq("flowcortex-uploads"), anyString(), anyInt());
        });
    }

    @Test
    void aKeptAttachmentIsTheStrippedBytesWrittenPendingAndRecordsTheHardenedSize() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            byte[] original = pngWithText(40, 30, "GPS 10.77,106.69");
            givenImage(context, assetId, "image/png", original.length);
            givenUploadBytes(context, "o/" + assetId, original);
            when(store.readPrefix("flowcortex-media", "support/r/m/1", 16)).thenReturn(Optional.of(PNG_PREFIX));

            List<StoredAttachment> kept = context.getBean(MediaJobs.class).keepAttachments("support/r/m",
                    List.of(upload(assetId, "image_1")), 5L * 1024 * 1024);

            org.mockito.ArgumentCaptor<byte[]> written = org.mockito.ArgumentCaptor.forClass(byte[].class);
            verify(store).put(eq("flowcortex-media"), eq("support/r/m/1"), eq("image/png"), written.capture(),
                    eq("support-pending"));
            assertThat(written.getValue()).isEqualTo(png(40, 30)).hasSizeLessThan(original.length);
            assertThat(kept).singleElement().extracting(StoredAttachment::sizeBytes)
                    .isEqualTo((long) png(40, 30).length);
        });
    }

    @Test
    void anImageCopyIsTheStrippedBytesWrittenWithTheRunInputTag() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            UUID runId = UUID.randomUUID();
            byte[] original = pngWithText(40, 30, "GPS 10.77,106.69");
            givenImage(context, assetId, "image/png", original.length);
            givenUploadBytes(context, "o/" + assetId, original);
            when(store.readPrefix(eq("flowcortex-media"), anyString(), eq(16))).thenReturn(Optional.of(PNG_PREFIX));

            context.getBean(MediaJobs.class).copyRunInputs(runId, List.of(upload(assetId, "image_1")));

            verify(store).put("flowcortex-media", "runs/" + runId + "/inputs/image_1", "image/png", png(40, 30),
                    "run-input");
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void anImageOverTwentyFiveMegapixelsIsRefusedOnUploadIdsBeforeAnyCopyIsWritten() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID asRun = UUID.randomUUID();
            UUID asAttachment = UUID.randomUUID();
            givenImage(context, asRun, "image/png", 100L);
            givenImage(context, asAttachment, "image/png", 100L);
            givenUploadBytes(context, "o/" + asRun, png(5001, 5000));
            givenUploadBytes(context, "o/" + asAttachment, png(5001, 5000));
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThatThrownBy(() -> jobs.copyRunInputs(UUID.randomUUID(), List.of(upload(asRun, "image_1"))))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadIds");
                        assertThat(english(e.detail())).isEqualTo("This image is too large: at most 25 megapixels.");
                    });
            assertThatThrownBy(() -> jobs.keepAttachments("support/r/m", List.of(upload(asAttachment, "image_1")),
                    5L * 1024 * 1024))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.imageTooLarge"));
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void aRenamedTextImageIsRefusedWithTheInvalidContentDetailNotThePixelOne() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            givenImage(context, assetId, "image/png", 20L);
            givenUploadBytes(context, "o/" + assetId, "my meeting notes, not a picture".getBytes());

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).copyRunInputs(UUID.randomUUID(),
                    List.of(upload(assetId, "image_1"))))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadIds");
                        assertThat(e.detail().code()).isEqualTo("upload.invalidImage");
                    });
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void anUploadGrantedForSupportIsMissingWhenResolvedAsARunInputAndViceVersa() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaJobs jobs = context.getBean(MediaJobs.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            when(store.head("flowcortex-uploads", "support-attachment/" + ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            when(store.head("flowcortex-uploads", ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            UUID runUpload = UUID.randomUUID();
            UUID supportUpload = UUID.randomUUID();
            when(store.head("flowcortex-uploads", ownerId + "/" + supportUpload)).thenReturn(Optional.empty());
            when(store.head("flowcortex-uploads", "support-attachment/" + ownerId + "/" + runUpload))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of(supportUpload)))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.again"));
            assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.SUPPORT_ATTACHMENT, ownerId,
                    List.of(runUpload)))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.again"));
            assertThat(jobs.resolveImageUploads(UploadPurpose.SUPPORT_ATTACHMENT, ownerId, List.of(uploadId)))
                    .singleElement().extracting(input -> input.input().objectKey())
                    .isEqualTo("support-attachment/" + ownerId + "/" + uploadId);
            assertThat(jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of(uploadId)))
                    .singleElement().extracting(input -> input.input().objectKey())
                    .isEqualTo(ownerId + "/" + uploadId);
        });
    }

    @Test
    void aKeptCopyWhoseBytesAreNotAnImageIsRefusedAndNothingIsKept() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            givenImage(context, assetId, "image/png", 40L);
            String prefix = "support/r/m";
            givenUploadBytes(context, "o/" + assetId, "plain text notes".getBytes());

            assertThatThrownBy(() -> jobs.keepAttachments(prefix, List.of(upload(assetId, "image_1")),
                    5L * 1024 * 1024))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadIds");
                        assertThat(e.detail().code()).isEqualTo("upload.attachmentNotImage");
                    });
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void aKeptCopyWhoseImageFormatIsNotItsDeclaredTypeIsRefused() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            givenImage(context, assetId, "image/png", 40L);
            givenUploadBytes(context, "o/" + assetId, jpeg(40, 30));

            assertThatThrownBy(() -> jobs.keepAttachments("support/r/m", List.of(upload(assetId, "image_1")),
                    5L * 1024 * 1024))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.field()).isEqualTo("uploadIds"));
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    /** Stores {@code bytes} as {@code image/png}, resolves the upload and serves the asset it registered. */
    private static List<MediaAssetInput> resolvedAsStoredPng(org.springframework.context.ApplicationContext context,
            UploadPurpose purpose, String keyPrefix, UUID uploadId, byte[] bytes) {
        S3MediaStore store = context.getBean(S3MediaStore.class);
        MediaAssetRepository assets = context.getBean(MediaAssetRepository.class);
        String key = keyPrefix + OWNER_ID + "/" + uploadId;
        when(store.head("flowcortex-uploads", key))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(bytes.length, "image/png")));
        when(store.readPrefix("flowcortex-uploads", key, 16)).thenReturn(Optional.of(Arrays.copyOf(bytes, 16)));
        givenUploadBytes(context, key, bytes);

        List<MediaAssetInput> inputs = context.getBean(MediaJobs.class)
                .resolveImageUploads(purpose, OWNER_ID, List.of(uploadId));

        org.mockito.ArgumentCaptor<MediaAsset> saved = org.mockito.ArgumentCaptor.forClass(MediaAsset.class);
        verify(assets).save(saved.capture());
        when(assets.findById(uploadId)).thenReturn(Optional.of(saved.getValue()));
        return inputs;
    }

    @Test
    void webpBytesStoredAsPngAreRegisteredAndCopiedIntoTheRunAsWebp() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID uploadId = UUID.randomUUID();
            UUID runId = UUID.randomUUID();
            String copyKey = "runs/" + runId + "/inputs/image_1";
            when(store.readPrefix("flowcortex-media", copyKey, 16)).thenReturn(Optional.of(WEBP_PREFIX));

            List<MediaAssetInput> inputs = resolvedAsStoredPng(context, UploadPurpose.RUN_INPUT, "", uploadId,
                    webp(40, 30));
            context.getBean(MediaJobs.class).copyRunInputs(runId, inputs);

            assertThat(context.getBean(MediaAssetRepository.class).findById(uploadId).orElseThrow().getMimeType())
                    .isEqualTo("image/webp");
            verify(store).put("flowcortex-media", copyKey, "image/webp", webp(40, 30), "run-input");
        });
    }

    @Test
    void aTextFileStoredAsPngIsStillRefusedAtRunStart() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            List<MediaAssetInput> inputs = resolvedAsStoredPng(context, UploadPurpose.RUN_INPUT, "",
                    UUID.randomUUID(), "my meeting notes, not a picture".getBytes());

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).copyRunInputs(UUID.randomUUID(), inputs))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.invalidImage"));
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void inspectingWebpBytesStoredAsPngReportsWebp() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID uploadId = UUID.randomUUID();
            String key = OWNER_ID + "/" + uploadId;
            when(store.head("flowcortex-uploads", key))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(webp(40, 30).length, "image/png")));
            when(store.readPrefix("flowcortex-uploads", key, 16)).thenReturn(Optional.of(WEBP_PREFIX));
            givenUploadBytes(context, key, webp(40, 30));

            assertThat(context.getBean(MediaJobs.class).inspectRunImage(OWNER_ID, uploadId).mimeType())
                    .isEqualTo("image/webp");
        });
    }

    @Test
    void anEmptyImageUploadIsRefusedWithoutReadingItsFirstBytes() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            when(store.head(anyString(), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(0L, "image/png")));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .resolveImageUploads(UploadPurpose.RUN_INPUT, OWNER_ID, List.of(UUID.randomUUID())))
                    .isInstanceOf(UploadRejectedException.class);
            verify(store, never()).readPrefix(anyString(), anyString(), anyInt());
        });
    }

    @Test
    void aKeptAttachmentOfWebpBytesStoredAsPngReportsWebp() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            when(store.readPrefix("flowcortex-media", "support/r/m/1", 16)).thenReturn(Optional.of(WEBP_PREFIX));

            List<MediaAssetInput> inputs = resolvedAsStoredPng(context, UploadPurpose.SUPPORT_ATTACHMENT,
                    "support-attachment/", UUID.randomUUID(), webp(40, 30));

            assertThat(context.getBean(MediaJobs.class).keepAttachments("support/r/m", inputs, 5L * 1024 * 1024))
                    .containsExactly(new StoredAttachment("flowcortex-media", "support/r/m/1", "image/webp",
                            webp(40, 30).length));
        });
    }

    @Test
    void aFailedKeepRetagPutsTheCopiesAlreadyKeptBackToPending() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            givenImage(context, first, "image/png", 40L);
            givenImage(context, second, "image/png", 40L);
            givenUploadBytes(context, "o/" + first, png(40, 30));
            givenUploadBytes(context, "o/" + second, png(40, 30));
            when(store.readPrefix(eq("flowcortex-media"), anyString(), eq(16))).thenReturn(Optional.of(PNG_PREFIX));
            doThrow(new IllegalStateException("store down")).when(store)
                    .retag("flowcortex-media", "support/r/m/2", "support-attachment");

            assertThatThrownBy(() -> jobs.keepAttachments("support/r/m",
                    List.of(upload(first, "image_1"), upload(second, "image_2")), 5L * 1024 * 1024))
                    .hasMessage("store down");
            verify(store).retag("flowcortex-media", "support/r/m/1", "support-pending");
        });
    }

    @Test
    void releasedAttachmentsGoBackToPendingAndOneFailureStillReleasesTheRest() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            doThrow(new IllegalStateException("store down")).when(store)
                    .retag("flowcortex-media", "support/r/m/1", "support-pending");

            assertThatThrownBy(() -> jobs.releaseAttachments(List.of(
                    new StoredAttachment("flowcortex-media", "support/r/m/1", "image/png", 40L),
                    new StoredAttachment("flowcortex-media", "support/r/m/2", "image/png", 40L))))
                    .hasMessage("store down");
            verify(store).retag("flowcortex-media", "support/r/m/2", "support-pending");
            jobs.releaseAttachments(List.of(
                    new StoredAttachment("flowcortex-media", "workflow-review/w/u/b/1", "image/png", 40L),
                    new StoredAttachment("flowcortex-media", "support/r/m/3", "image/png", 40L)));
            verify(store).retag("flowcortex-media", "workflow-review/w/u/b/1", "review-pending");
            verify(store).retag("flowcortex-media", "support/r/m/3", "support-pending");
            assertThatThrownBy(() -> jobs.releaseAttachments(List.of(
                    new StoredAttachment("flowcortex-media", "runs/r/inputs/a", "image/png", 40L))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> jobs.releaseAttachments(List.of(
                    new StoredAttachment("flowcortex-uploads", "support/r/m/1", "image/png", 40L))))
                    .isInstanceOf(IllegalArgumentException.class);
        });
    }

    private static String givenProfileUpload(org.springframework.context.ApplicationContext context, UUID ownerId,
            UUID uploadId, byte[] bytes) {
        String key = "profile-image/" + ownerId + "/" + uploadId;
        when(context.getBean(S3MediaStore.class).head("flowcortex-uploads", key))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(bytes.length, "image/png")));
        when(context.getBean(MediaAssetRepository.class).findById(uploadId)).thenReturn(Optional.empty(),
                Optional.of(new MediaAsset(uploadId, ownerId, SPACE_ID, "image", "flowcortex-uploads", key,
                        "image/png", bytes.length, null, Instant.now())));
        when(context.getBean(S3MediaStore.class).read(eq("flowcortex-uploads"), eq(key), anyInt()))
                .thenReturn(bytes);
        return key;
    }

    @Test
    void aProfileImageIsResolvedOnlyUnderItsPurpose() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            when(store.head("flowcortex-uploads", ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            when(store.head("flowcortex-uploads", "support-attachment/" + ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).keepProfileImage(ownerId, uploadId,
                    "profile/u/avatar/1"))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.again"));
            verify(store).head("flowcortex-uploads", "profile-image/" + ownerId + "/" + uploadId);
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void aKeptProfileImageIsTheStrippedBytesWithItsDimensions() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            byte[] original = pngWithText(40, 30, "GPS 10.77,106.69");
            givenProfileUpload(context, ownerId, uploadId, original);

            KeptImage kept = context.getBean(MediaJobs.class).keepProfileImage(ownerId, uploadId,
                    "profile/u/avatar/1");

            org.mockito.ArgumentCaptor<byte[]> written = org.mockito.ArgumentCaptor.forClass(byte[].class);
            verify(store).put(eq("flowcortex-media"), eq("profile/u/avatar/1"), eq("image/png"), written.capture(),
                    eq("profile-released"));
            assertThat(written.getValue()).isEqualTo(png(40, 30)).hasSizeLessThan(original.length);
            assertThat(kept).isEqualTo(new KeptImage("flowcortex-media", "profile/u/avatar/1", "image/png",
                    png(40, 30).length, 40, 30));
        });
    }

    @Test
    void aKeptProfileImageStaysPendingUntilConfirmed() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            givenProfileUpload(context, ownerId, uploadId, png(40, 30));

            context.getBean(MediaJobs.class).keepProfileImage(ownerId, uploadId, "profile/u/avatar/1");

            verify(store).put(eq("flowcortex-media"), eq("profile/u/avatar/1"), eq("image/png"),
                    any(byte[].class), eq("profile-released"));
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void aProfileImageThatIsNotTheImageItWasDeclaredAsOrIsOverThePixelCapIsRefusedAndNothingIsWritten() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaJobs jobs = context.getBean(MediaJobs.class);
            UUID ownerId = UUID.randomUUID();
            UUID text = UUID.randomUUID();
            UUID huge = UUID.randomUUID();
            givenProfileUpload(context, ownerId, text, "not an image".getBytes());
            givenProfileUpload(context, ownerId, huge, png(5001, 5000));

            assertThatThrownBy(() -> jobs.keepProfileImage(ownerId, text, "profile/u/avatar/1"))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.attachmentNotImage"));
            assertThatThrownBy(() -> jobs.keepProfileImage(ownerId, huge, "profile/u/avatar/1"))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.imageTooLarge"));
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void confirmingProfileImagesRetagsThemKept() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);

            context.getBean(MediaJobs.class).confirmProfileImages(List.of("profile/u/avatar/1", "profile/u/cover/2"));

            verify(store).retag("flowcortex-media", "profile/u/avatar/1", "profile-image");
            verify(store).retag("flowcortex-media", "profile/u/cover/2", "profile-image");
        });
    }

    @Test
    void aProfileImageOutsideTheProfilePrefixIsRefused() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaJobs jobs = context.getBean(MediaJobs.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            List<String> outside = List.of("support/r/m/1", "runs/r/inputs/a", "profile/", "profile/../runs/x",
                    "profile/u/");

            for (String key : outside) {
                assertThatThrownBy(() -> jobs.keepProfileImage(ownerId, uploadId, key)).as(key)
                        .isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> jobs.confirmProfileImages(List.of("profile/u/avatar/1", key))).as(key)
                        .isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> jobs.releaseProfileImages(List.of(key))).as(key)
                        .isInstanceOf(IllegalArgumentException.class);
            }
            verify(store, never()).head(anyString(), anyString());
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void releasingProfileImagesRetagsThemReleasedAndOneFailureStillReleasesTheRest() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            doThrow(new IllegalStateException("store down")).when(store)
                    .retag("flowcortex-media", "profile/u/avatar/1", "profile-released");

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .releaseProfileImages(List.of("profile/u/avatar/1", "profile/u/avatar/2")))
                    .hasMessage("store down");
            verify(store).retag("flowcortex-media", "profile/u/avatar/2", "profile-released");
        });
    }

    @Test
    void anAttachmentOverTheCallersLimitOrNotAnImageIsRefusedBeforeAnythingIsCopied() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID large = UUID.randomUUID();
            UUID video = UUID.randomUUID();
            givenImage(context, large, "image/jpeg", 5L * 1024 * 1024 + 1);
            givenImage(context, video, "video/mp4", 100L);

            assertThatThrownBy(() -> jobs.keepAttachments("support/r/m", List.of(upload(large, "image_1")),
                    5L * 1024 * 1024)).isInstanceOf(UploadRejectedException.class);
            assertThatThrownBy(() -> jobs.keepAttachments("support/r/m", List.of(upload(video, "image_1")),
                    5L * 1024 * 1024)).isInstanceOf(UploadRejectedException.class);
            assertThatThrownBy(() -> jobs.keepAttachments("runs/r/inputs", List.of(upload(large, "image_1")),
                    5L * 1024 * 1024)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> jobs.keepAttachments("support/r/m", List.of(), 5L * 1024 * 1024))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(store, never()).read(anyString(), anyString(), anyInt());
        });
    }

    @Test
    void aDriveFileIsResolvedOnlyUnderTheDriveItemPurposeOfItsOwner() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID runUpload = UUID.randomUUID();
            UUID ownedElsewhere = UUID.randomUUID();
            when(store.head("flowcortex-uploads", ownerId + "/" + runUpload))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            when(store.head("flowcortex-uploads", "drive-item/" + ownerId + "/" + ownedElsewhere))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            givenImage(context, ownedElsewhere, "image/png", 16L);

            for (UUID uploadId : List.of(runUpload, ownedElsewhere)) {
                assertThatThrownBy(() -> jobs.keepDriveFile(ownerId, uploadId, "image", SPACE_ID, UUID.randomUUID()))
                        .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                            assertThat(e.field()).isEqualTo("uploadId");
                            assertThat(e.detail().code()).isEqualTo("upload.again");
                        });
            }
            verify(store, never()).read(anyString(), anyString(), anyInt());
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void aDriveFileWhoseKindDiffersFromTheContentTypeIsRefusedBeforeAnyCopy() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            when(store.head("flowcortex-uploads", "drive-item/" + ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, uploadId, "video", SPACE_ID, UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("contentType");
                        assertThat(e.detail().code()).isEqualTo("drive.contentType.mismatch");
                    });
            verify(store, never()).read(anyString(), anyString(), anyInt());
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void aDriveFileIsReportedUnavailableWhenTheObjectStoreDoesNotAnswer() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            SdkClientException outage = SdkClientException.create("connection refused");
            when(store.head("flowcortex-uploads", "drive-item/" + ownerId + "/" + uploadId)).thenThrow(outage);

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, uploadId, "video", SPACE_ID, UUID.randomUUID()))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCause(outage);
        });
    }

    @Test
    void aDriveCopyThatTimesOutIsReportedUnavailable() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            when(store.head("flowcortex-uploads", "drive-item/" + ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "video/mp4")));
            ApiCallTimeoutException timeout = ApiCallTimeoutException.create(1000L);
            doThrow(timeout).when(store).copy(anyString(), anyString(), anyString(), anyString(), anyString());

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, uploadId, "video", SPACE_ID, UUID.randomUUID()))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCause(timeout);
        });
    }

    @Test
    void aDriveImageIsHardenedAndWrittenPendingUnderTheSpaceAndItem() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            UUID itemId = UUID.randomUUID();
            String uploadKey = "drive-item/" + ownerId + "/" + uploadId;
            byte[] original = pngWithText(40, 30, "GPS 10.77,106.69");
            when(store.head("flowcortex-uploads", uploadKey))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(original.length, "image/png")));
            givenUploadBytes(context, uploadKey, original);
            String key = "drive/" + SPACE_ID + "/" + itemId;
            when(store.readPrefix("flowcortex-media", key, 16)).thenReturn(Optional.of(PNG_PREFIX));

            StoredDriveFile kept = context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, uploadId, "image", SPACE_ID, itemId);

            assertThat(kept).isEqualTo(new StoredDriveFile("flowcortex-media", key, itemId + ".png", "image/png",
                    png(40, 30).length, "image"));
            verify(store).put("flowcortex-media", key, "image/png", png(40, 30), "drive-pending");
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void aDriveImageOverTheMegapixelCapIsRefusedOnTheUploadFieldBeforeAnythingIsWritten() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            String uploadKey = "drive-item/" + ownerId + "/" + uploadId;
            when(store.head("flowcortex-uploads", uploadKey))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(60L, "image/png")));
            givenUploadBytes(context, uploadKey, png(5001, 5000));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, uploadId, "image", SPACE_ID, UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(e.detail().code()).isEqualTo("upload.imageTooLarge");
                    });
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void aDriveVideoIsCopiedPendingAndContentChecked() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            UUID itemId = UUID.randomUUID();
            String uploadKey = "drive-item/" + ownerId + "/" + uploadId;
            String key = "drive/" + SPACE_ID + "/" + itemId;
            when(store.head("flowcortex-uploads", uploadKey))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(4096L, "video/mp4")));
            when(store.readPrefix("flowcortex-media", key, 16)).thenReturn(Optional.of(MP4_PREFIX));

            StoredDriveFile kept = context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, uploadId, "video", SPACE_ID, itemId);

            assertThat(kept).isEqualTo(new StoredDriveFile("flowcortex-media", key, itemId + ".mp4", "video/mp4",
                    4096L, "video"));
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store);
            order.verify(store).copy("flowcortex-uploads", uploadKey, "flowcortex-media", key, "drive-pending");
            order.verify(store).readPrefix("flowcortex-media", key, 16);

            UUID other = UUID.randomUUID();
            String otherKey = "drive-item/" + ownerId + "/" + other;
            UUID otherItem = UUID.randomUUID();
            when(store.head("flowcortex-uploads", otherKey))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(4096L, "video/mp4")));
            when(store.readPrefix("flowcortex-media", "drive/" + SPACE_ID + "/" + otherItem, 16))
                    .thenReturn(Optional.of(PNG_PREFIX));
            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepDriveFile(ownerId, other, "video", SPACE_ID, otherItem))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.field()).isEqualTo("uploadId"));
        });
    }

    @Test
    void confirmRetagsKeptAndReleaseRetagsPendingOnlyUnderDrive() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            StoredDriveFile file = new StoredDriveFile("flowcortex-media", "drive/s/i", "i.png", "image/png", 5L,
                    "image");

            jobs.confirmDriveFile(file);
            jobs.releaseDriveFile(file);

            verify(store).retag("flowcortex-media", "drive/s/i", "drive-file");
            verify(store).retag("flowcortex-media", "drive/s/i", "drive-pending");
            for (StoredDriveFile bad : List.of(
                    new StoredDriveFile("flowcortex-media", "support/r/m/1", "x.png", "image/png", 5L, "image"),
                    new StoredDriveFile("flowcortex-uploads", "drive/s/i", "x.png", "image/png", 5L, "image"))) {
                assertThatThrownBy(() -> jobs.confirmDriveFile(bad)).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> jobs.releaseDriveFile(bad)).isInstanceOf(IllegalArgumentException.class);
            }
            verify(store, never()).retag("flowcortex-media", "support/r/m/1", "drive-file");
        });
    }

    @Test
    void aDriveFileIsRefusedWithMediaDisabled() {
        runner.withPropertyValues("flowcortex.media.enabled=false").run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepDriveFile(UUID.randomUUID(), UUID.randomUUID(), "image", SPACE_ID, UUID.randomUUID()))
                    .isInstanceOf(MediaStoreUnavailableException.class);
            verify(store, never()).head(anyString(), anyString());
        });
    }

    @Test
    void keepingADriveFileRefusesToJoinATransaction() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.keepDriveFile(UUID.randomUUID(),
                    UUID.randomUUID(), "image", SPACE_ID, UUID.randomUUID())))
                    .isInstanceOf(IllegalTransactionStateException.class);
            verify(context.getBean(S3MediaStore.class), never()).head(anyString(), anyString());
        });
    }

    @Test
    void reviewImagesAreKeptUnderTheWorkflowReviewRootWithTheirOwnTags() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID image = UUID.randomUUID();
            givenImage(context, image, "image/png", 100L);
            givenUploadBytes(context, "o/" + image, png(40, 30));
            String prefix = "workflow-review/" + UUID.randomUUID() + "/" + UUID.randomUUID() + "/" + UUID.randomUUID();
            when(store.readPrefix("flowcortex-media", prefix + "/1", 16)).thenReturn(Optional.of(PNG_PREFIX));

            jobs.keepAttachments(prefix, List.of(upload(image, "image_1")), 5L * 1024 * 1024);

            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store);
            order.verify(store).put("flowcortex-media", prefix + "/1", "image/png", png(40, 30), "review-pending");
            order.verify(store).retag("flowcortex-media", prefix + "/1", "review-image");
            verify(store, never()).retag(eq("flowcortex-media"), anyString(), eq("support-attachment"));
        });
    }

    @Test
    void keepingAttachmentsRefusesToJoinATransaction() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID assetId = UUID.randomUUID();
            givenImage(context, assetId, "image/png", 40L);

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.keepAttachments("support/r/m",
                    List.of(upload(assetId, "image_1")), 5L * 1024 * 1024)))
                    .isInstanceOf(IllegalTransactionStateException.class);
            verify(context.getBean(S3MediaStore.class), never()).read(anyString(), anyString(), anyInt());
        });
    }

    @Test
    void withTheContentCheckOffAKeptCopyIsKeptWithoutReadingIt() {
        runner.withPropertyValues("flowcortex.media.upload.content-check.enabled=false").run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID assetId = UUID.randomUUID();
            givenImage(context, assetId, "image/jpeg", 40L);
            givenUploadBytes(context, "o/" + assetId, jpeg(40, 30));

            context.getBean(MediaJobs.class).keepAttachments("support/r/m", List.of(upload(assetId, "image_1")),
                    5L * 1024 * 1024);

            verify(store).put("flowcortex-media", "support/r/m/1", "image/jpeg", jpeg(40, 30), "support-pending");
            verify(store, never()).readPrefix(anyString(), anyString(), anyInt());
            verify(store).retag("flowcortex-media", "support/r/m/1", "support-attachment");
        });
    }

    private static String contentUploadKey(UUID ownerId, UUID uploadId) {
        return "content-media/" + ownerId + "/" + uploadId;
    }

    private static void givenContentUpload(org.springframework.context.ApplicationContext context, UUID ownerId,
            UUID uploadId, String contentType, long size) {
        when(context.getBean(S3MediaStore.class).head("flowcortex-uploads", contentUploadKey(ownerId, uploadId)))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(size, contentType)));
    }

    @Test
    void keepContentMediaCopiesAnImageHardenedToContentIdTaggedContent() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            UUID mediaId = UUID.randomUUID();
            byte[] original = pngWithText(40, 30, "GPS 10.77,106.69");
            givenContentUpload(context, owner, upload, "image/png", original.length);
            givenUploadBytes(context, contentUploadKey(owner, upload), original);
            when(store.readPrefix("flowcortex-media", "content/" + mediaId, 16)).thenReturn(Optional.of(PNG_PREFIX));

            StoredContentMedia kept = jobs.keepContentMedia(owner, upload, mediaId);

            assertThat(kept).isEqualTo(new StoredContentMedia("flowcortex-media", "content/" + mediaId, "image/png",
                    "image", png(40, 30).length));
            assertThat(kept.sizeBytes()).isLessThan(original.length);
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store);
            order.verify(store).read("flowcortex-uploads", contentUploadKey(owner, upload), 10 * 1024 * 1024);
            order.verify(store).put("flowcortex-media", "content/" + mediaId, "image/png", png(40, 30),
                    "content-pending");
            order.verify(store).readPrefix("flowcortex-media", "content/" + mediaId, 16);
            order.verify(store).retag("flowcortex-media", "content/" + mediaId, "content");
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void keepContentMediaCopiesAVideoServerSideAndChecksItsFirstBytes() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            UUID mediaId = UUID.randomUUID();
            givenContentUpload(context, owner, upload, "video/mp4", 4_000_000L);
            when(store.readPrefix("flowcortex-media", "content/" + mediaId, 16)).thenReturn(Optional.of(MP4_PREFIX));

            StoredContentMedia kept = jobs.keepContentMedia(owner, upload, mediaId);

            assertThat(kept).isEqualTo(new StoredContentMedia("flowcortex-media", "content/" + mediaId, "video/mp4",
                    "video", 4_000_000L));
            org.mockito.InOrder order = org.mockito.Mockito.inOrder(store);
            order.verify(store).copy("flowcortex-uploads", contentUploadKey(owner, upload), "flowcortex-media",
                    "content/" + mediaId, "content-pending");
            order.verify(store).readPrefix("flowcortex-media", "content/" + mediaId, 16);
            order.verify(store).retag("flowcortex-media", "content/" + mediaId, "content");
            verify(store, never()).read(anyString(), anyString(), anyInt());
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
        });
    }

    @Test
    void withTheContentCheckOffAContentVideoIsRetaggedWithoutReadingIt() {
        runner.withPropertyValues("flowcortex.media.upload.content-check.enabled=false").run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            UUID mediaId = UUID.randomUUID();
            givenContentUpload(context, owner, upload, "video/webm", 1_000L);

            context.getBean(MediaJobs.class).keepContentMedia(owner, upload, mediaId);

            verify(store, never()).readPrefix(anyString(), anyString(), anyInt());
            verify(store).retag("flowcortex-media", "content/" + mediaId, "content");
        });
    }

    @Test
    void aCopyWhoseContentIsNotItsKindStaysContentPendingAndIsRefused() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID video = UUID.randomUUID();
            UUID videoMedia = UUID.randomUUID();
            givenContentUpload(context, owner, video, "video/mp4", 4_000L);
            when(store.readPrefix("flowcortex-media", "content/" + videoMedia, 16))
                    .thenReturn(Optional.of("plain text notes".getBytes()));
            UUID image = UUID.randomUUID();
            UUID imageMedia = UUID.randomUUID();
            givenContentUpload(context, owner, image, "image/png", 40L);
            givenUploadBytes(context, contentUploadKey(owner, image), "plain text notes".getBytes());

            assertThatThrownBy(() -> jobs.keepContentMedia(owner, video, videoMedia))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(e.detail().code()).isEqualTo("upload.invalidVideo");
                        assertThat(e.detail().args()).containsExactly(".mp4, .webm");
                    });
            assertThatThrownBy(() -> jobs.keepContentMedia(owner, image, imageMedia))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(e.detail().code()).isEqualTo("upload.invalidImage");
                        assertThat(e.detail().args()).containsExactly(".jpg, .jpeg, .png, .webp");
                    });
            verify(store).copy("flowcortex-uploads", contentUploadKey(owner, video), "flowcortex-media",
                    "content/" + videoMedia, "content-pending");
            verify(store, never()).put(anyString(), anyString(), anyString(), any(byte[].class), anyString());
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void anUploadGrantedForARunInputIsMissingAsContentMedia() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            when(store.head("flowcortex-uploads", owner + "/" + upload))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            when(store.head("flowcortex-uploads", contentUploadKey(owner, upload))).thenReturn(Optional.empty());

            assertThatThrownBy(() -> jobs.keepContentMedia(owner, upload, UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(e.detail().code()).isEqualTo("upload.again");
                    });
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
            verify(store, never()).read(anyString(), anyString(), anyInt());
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void anotherOwnersUploadIsMissing() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID stranger = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            givenContentUpload(context, owner, upload, "image/png", 16L);
            when(context.getBean(MediaAssetRepository.class).findById(upload)).thenReturn(Optional.of(new MediaAsset(
                    upload, stranger, SPACE_ID, "image", "flowcortex-uploads", contentUploadKey(stranger, upload),
                    "image/png", 16L, null, Instant.now())));
            when(store.head("flowcortex-uploads", contentUploadKey(stranger, upload))).thenReturn(Optional.empty());

            assertThatThrownBy(() -> jobs.keepContentMedia(owner, upload, UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(e.detail().code()).isEqualTo("upload.again"));
            verify(store, never()).read(anyString(), anyString(), anyInt());
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void keepContentMediaRefusesToRunInsideATransaction() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID owner = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            givenContentUpload(context, owner, upload, "video/mp4", 16L);

            assertThatThrownBy(() -> tx.executeWithoutResult(
                    status -> jobs.keepContentMedia(owner, upload, UUID.randomUUID())))
                    .isInstanceOf(IllegalTransactionStateException.class);
            verify(store, never()).head(anyString(), anyString());
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void releaseContentMediaRetagsContentPending() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID mediaId = UUID.randomUUID();

            context.getBean(MediaJobs.class).releaseContentMedia(
                    new StoredContentMedia("flowcortex-media", "content/" + mediaId, "image/png", "image", 40L));

            verify(store).retag("flowcortex-media", "content/" + mediaId, "content-pending");
        });
    }

    @Test
    void releaseContentMediaRefusesAKeyOutsideContent() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);

            assertThatThrownBy(() -> jobs.releaseContentMedia(
                    new StoredContentMedia("flowcortex-media", "support/r/m/1", "image/png", "image", 40L)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> jobs.releaseContentMedia(
                    new StoredContentMedia("flowcortex-uploads", "content/a", "image/png", "image", 40L)))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void aFailedCopyStopsTheRunFromBindingAnything() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaAssetBindingRepository bindings = context.getBean(MediaAssetBindingRepository.class);
            UUID runId = UUID.randomUUID();
            UUID assetId = UUID.randomUUID();
            givenRegistered(context, assetId, "video");
            doThrow(new IllegalStateException("store unreachable"))
                    .when(store).copy("uploads", "a", "flowcortex-media", "runs/" + runId + "/inputs/image_1");

            assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(
                    new MediaAssetInput(assetId, new MediaJobInput("image_1", "uploads", "a")))))
                    .isInstanceOf(IllegalStateException.class);
            verify(bindings, never()).saveAll(any());
        });
    }

    @Test
    void outputWrittenBeforeTheAttemptScopedPrefixLandedIsStillRegisteredOnAttemptOne() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            MediaAssetRepository repository = context.getBean(MediaAssetRepository.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID runId = UUID.randomUUID();
            UUID stepId = UUID.randomUUID();
            MediaOutput legacy = new MediaOutput("video", "flowcortex-media",
                    "runs/" + runId + "/steps/4/video.mp4", "video/mp4", 42L, null);

            tx.executeWithoutResult(status -> jobs.registerOutputs(UUID.randomUUID(), runId, stepId, 4, (short) 1,
                    List.of(legacy)));

            org.mockito.ArgumentCaptor<Iterable<MediaAsset>> saved = org.mockito.ArgumentCaptor.forClass(Iterable.class);
            verify(repository).saveAll(saved.capture());
            assertThat(saved.getValue().iterator().next().getObjectKey()).isEqualTo(legacy.objectKey());
        });
    }

    @Test
    void legacyPrefixIsRefusedOnAnyAttemptAfterTheFirst() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            UUID runId = UUID.randomUUID();
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.registerOutputs(UUID.randomUUID(),
                    runId, UUID.randomUUID(), 4, (short) 2,
                    List.of(new MediaOutput("video", "flowcortex-media",
                            "runs/" + runId + "/steps/4/video.mp4", "video/mp4", 42L, null)))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Worker output is outside the current run prefix");
        });
    }

    @Test
    void outputOutsideTheCurrentRunPrefixIsRejected() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jobs.registerOutputs(UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID(), 1, (short) 1,
                    List.of(new MediaOutput("video", "flowcortex-media", "runs/another/video.mp4",
                            "video/mp4", 42L, null)))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Worker output is outside the current run prefix");
        });
    }

    @Test
    void limitsForProbeReturnTheConfiguredValues() {
        runner.withPropertyValues("flowcortex.media.queue-timeout=45m", "flowcortex.media.max-runtime.probe=7m")
                .run(context -> assertThat(context.getBean(MediaJobs.class).limitsFor("probe"))
                        .isEqualTo(new MediaLimits(Duration.ofMinutes(45), Duration.ofMinutes(7), 524_288_000L)));
    }

    @Test
    void limitsForExtractAudioReturnTheConfiguredValues() {
        runner.withPropertyValues("flowcortex.media.max-runtime.extract_audio=8m")
        .run(
            context -> assertThat(context.getBean(MediaJobs.class).limitsFor("extract_audio"))
                    .isEqualTo(new MediaLimits(Duration.ofMinutes(30), Duration.ofMinutes(8), 524_288_000L)));
    }

    @Test
    void limitsForAnUnknownCapabilityIsRefused() {
        runner.run(context -> assertThatThrownBy(() -> context.getBean(MediaJobs.class).limitsFor("transcode"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("transcode"));
    }

    @Test
    void uploadExtensionsMapThroughTheCanonicalTable() {
        runner.run(context -> assertThat(context.getBean(MediaProperties.class).upload().mimeTypes())
                .containsExactly(
                        Map.entry("mp4", "video/mp4"),
                        Map.entry("mov", "video/quicktime"),
                        Map.entry("webm", "video/webm"),
                        Map.entry("mkv", "video/x-matroska"),
                        Map.entry("m4a", "audio/mp4"),
                        Map.entry("mp3", "audio/mpeg"),
                        Map.entry("wav", "audio/wav"),
                        Map.entry("jpg", "image/jpeg"),
                        Map.entry("jpeg", "image/jpeg"),
                        Map.entry("png", "image/png"),
                        Map.entry("webp", "image/webp")));
    }

    @Test
    void anUploadExtensionOutsideTheCanonicalTableFailsStartup() {
        runner.withPropertyValues("flowcortex.media.upload.extensions=mp4,exe")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("exe");
                });
    }

    // @Test
    // void aCapabilityWithoutAMaxRuntimeFailsStartup() {
    //     runner.withPropertyValues("flowcortex.media.max-runtime.probe=")
    //             .run(context -> assertThat(context).hasFailed());
    // }
    @Test
    void aCapabilityWithoutAMaxRuntimeFailsStartup() {
        runner.withPropertyValues("flowcortex.media.max-runtime.extract_audio=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .hasMessageContaining("max-runtime.extract_audio");
                });
    }

    @Test
    void aValidationFailureLeavesTheCallersTransactionCommittable() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            assertThatCode(() -> tx.executeWithoutResult(status -> {
                assertThatThrownBy(() -> jobs.enqueue(job(null))).isInstanceOf(ConstraintViolationException.class);
                assertThat(status.isRollbackOnly()).isFalse();
            })).doesNotThrowAnyException();
            assertThat(context.getBean(EventCapture.class).events).isEmpty();
        });
    }

    @Test
    void aConsumerTimeoutShorterThanTheProviderCeilingFailsStartup() {
        runner.withPropertyValues(VIDEO_OPS_AT_5M).withPropertyValues(
                "flowcortex.media.max-runtime.probe=5m",
                "flowcortex.media.max-runtime.extract_audio=5m",
                "flowcortex.media.max-runtime.align_audio=5m",
                "flowcortex.media.max-runtime.render_video=5m",
                "flowcortex.media.max-runtime.separate_audio=5m",
                "flowcortex.media.max-runtime.fetch_video=5m",
                "flowcortex.media.max-runtime.compose_dub=5m",
                "flowcortex.media.provider-max-runtime=10m",
                "flowcortex.media.consumer-timeout=12m")
        .run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("provider-max-runtime");
        });
    }

    @Test
    void aConsumerTimeoutShorterThanTheVideoCeilingFailsStartup() {
        runner.withPropertyValues(
                "flowcortex.media.provider-video-max-runtime=1081s",
                "flowcortex.media.consumer-timeout=20m")
        .run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("provider-video-max-runtime");
        });
    }

    @Test
    void theProviderLimitsComeFromTheProviderPropertiesNotAMediaCapability() {
        runner.withPropertyValues(
                "flowcortex.media.provider-max-runtime=3m",
                "flowcortex.media.provider-queue-timeout=9m",
                "flowcortex.media.provider-video-max-runtime=11m",
                "flowcortex.media.provider-video-queue-timeout=17m")
        .run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            for (String capability : List.of("generate_script", "generate_storyboard", "generate_speech")) {
                MediaLimits limits = jobs.providerLimits(capability);
                assertThat(limits.maxRuntime()).as(capability).isEqualTo(Duration.ofMinutes(3));
                assertThat(limits.queueTimeout()).as(capability).isEqualTo(Duration.ofMinutes(9));
            }
            MediaLimits video = jobs.providerLimits("generate_video");
            assertThat(video.maxRuntime()).isEqualTo(Duration.ofMinutes(11));
            assertThat(video.queueTimeout()).isEqualTo(Duration.ofMinutes(17));
        });
    }

    @Test
    void aMissingProviderCeilingFailsStartupInsteadOfDefaulting() {
        withoutProperty("flowcortex.media.provider-max-runtime")
                .run(context -> assertThat(context).hasFailed());
        withoutProperty("flowcortex.media.provider-video-max-runtime")
                .run(context -> assertThat(context).hasFailed());
        withoutProperty("flowcortex.media.provider-video-queue-timeout")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void aConsumerTimeoutThatDoesNotOutlastTheLongestRunPlusBackoffAndMarginFailsStartup() {
        runner.withPropertyValues(VIDEO_OPS_AT_5M).withPropertyValues(
                "flowcortex.media.max-runtime.probe=5m",
                "flowcortex.media.max-runtime.extract_audio=5m",
                "flowcortex.media.max-runtime.align_audio=5m",
                "flowcortex.media.max-runtime.render_video=5m",
                "flowcortex.media.max-runtime.separate_audio=5m",
                "flowcortex.media.max-runtime.fetch_video=5m",
                "flowcortex.media.max-runtime.compose_dub=5m",
                "flowcortex.media.consumer-timeout=7m")
        .run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("consumer-timeout");
        });

        runner.withPropertyValues(VIDEO_OPS_AT_5M).withPropertyValues(
                "flowcortex.media.max-runtime.probe=5m",
                "flowcortex.media.max-runtime.extract_audio=5m",
                "flowcortex.media.max-runtime.align_audio=5m",
                "flowcortex.media.max-runtime.render_video=5m",
                "flowcortex.media.max-runtime.separate_audio=5m",
                "flowcortex.media.max-runtime.fetch_video=5m",
                "flowcortex.media.max-runtime.compose_dub=5m",
                "flowcortex.media.provider-video-max-runtime=5m",
                "flowcortex.media.consumer-timeout=421s")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void aMissingVideoOpsMaxRuntimeKeyFailsStartupNamingTheKey() {
        for (MediaCapability capability : EnumSet.range(MediaCapability.INSPECT, MediaCapability.COMPOSE_SALES_DUB)) {
            String key = "flowcortex.media.max-runtime." + capability.value();
            withoutProperty(key).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(key + " is not set");
            });
        }
    }

    @Test
    void aNineteenMinuteVideoOpsMaxRuntimeFailsTheConsumerTimeoutRule() {
        runner.withPropertyValues("flowcortex.media.max-runtime.flip=19m").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("consumer-timeout");
        });
    }

    @Test
    void aMissingEnabledOrPathStyleFlagFailsStartupInsteadOfDefaultingToFalse() {
        withoutProperty("flowcortex.media.enabled").run(context -> assertThat(context).hasFailed());
        withoutProperty("flowcortex.media.s3.path-style").run(context -> assertThat(context).hasFailed());
    }

    private static ApplicationContextRunner withoutProperty(String key) {
        String[] kept = Arrays.stream(VALID_PROPERTIES).filter(p -> !p.startsWith(key + "=")).toArray(String[]::new);
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class, MediaConfig.class, MediaJobsImpl.class)
                .withPropertyValues(kept);
    }

    private static S3MediaStore.PresignedPut signed() {
        return new S3MediaStore.PresignedPut("http://localhost:9000/flowcortex-uploads/o/u?X-Amz-Signature=abc",
                Map.of("Content-Type", "video/quicktime"), Instant.parse("2026-09-30T10:15:00Z"));
    }

    @Test
    void anUploadGrantSignsAServerChosenKeyForTheCanonicalTypeOfTheExtension(CapturedOutput output) {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            when(store.presignPut(anyString(), anyString(), anyString(), anyLong(), any())).thenReturn(signed());
            UUID ownerId = UUID.randomUUID();

            UploadGrant grant = context.getBean(MediaJobs.class).prepareUpload(UploadPurpose.RUN_INPUT, ownerId,
                    "IMG_0412.MOV", 16L);

            verify(store).presignPut("flowcortex-uploads", ownerId + "/" + grant.uploadId(), "video/quicktime", 16L,
                    Duration.ofMinutes(15));
            assertThat(grant.method()).isEqualTo("PUT");
            assertThat(grant.url()).isEqualTo(signed().url());
            assertThat(grant.headers()).containsExactly(Map.entry("Content-Type", "video/quicktime"));
            assertThat(grant.expiresAt()).isEqualTo(signed().expiresAt());
            assertThat(grant.maxBytes()).isEqualTo(524_288_000L);
            assertThat(output.getAll()).contains("flowcortex-uploads", ownerId + "/" + grant.uploadId(), "16")
                    .doesNotContain("X-Amz-", "IMG_0412");
            assertThat(grant.toString()).contains(grant.uploadId().toString()).doesNotContain("X-Amz-", "localhost:9000");
        });
    }

    @Test
    void aDownloadIsSignedAsAnAttachmentNamedAfterTheOutputAndLoggedWithoutItsUrl(CapturedOutput output) {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            S3MediaStore.PresignedGet signed = new S3MediaStore.PresignedGet(
                    "http://localhost:9000/flowcortex-media/runs/r/steps/1/video-details.json?X-Amz-Signature=abc",
                    Instant.parse("2026-09-30T10:15:00Z"));
            when(store.presignGet(anyString(), anyString(), anyString(), any())).thenReturn(signed);

            MediaDownload download = context.getBean(MediaJobs.class)
                    .presignedGet("flowcortex-media", "runs/r/steps/1/video-details.json", "video-details.json");

            verify(store).presignGet("flowcortex-media", "runs/r/steps/1/video-details.json",
                    "attachment; filename=\"video-details.json\"", Duration.ofMinutes(15));
            assertThat(download.url()).isEqualTo(signed.url());
            assertThat(download.expiresAt()).isEqualTo(signed.expiresAt());
            assertThat(output.getAll()).contains("flowcortex-media", "runs/r/steps/1/video-details.json")
                    .doesNotContain("X-Amz-");
            assertThat(download.toString()).doesNotContain("X-Amz-", "localhost:9000");
        });
    }

    @Test
    void aDownloadOutsideTheMediaBucketOrUnderANameThatIsNotPlainIsRefusedAndNothingIsSigned() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThatThrownBy(() -> jobs.presignedGet("flowcortex-uploads", "u/up", "video-details.json"))
                    .isInstanceOf(IllegalArgumentException.class);
            for (String name : List.of("a\"b.json", "a\r\nSet-Cookie: x", "../x.json", "")) {
                assertThatThrownBy(() -> jobs.presignedGet("flowcortex-media", "runs/r/steps/1/x", name))
                        .as(name).isInstanceOf(IllegalArgumentException.class);
            }
            verify(context.getBean(S3MediaStore.class), never()).presignGet(any(), any(), any(), any());
        });
    }

    @Test
    void aRunObjectIsWrittenUnderItsStepInTheUploadsBucketAndDescribedLikeAWorkerOutput(CapturedOutput output) {
        runner.run(context -> {
            UUID runId = UUID.randomUUID();
            byte[] voice = {1, 2, 3};

            MediaOutput stored = context.getBean(MediaJobs.class).putRunObject(runId, 7, "voice.wav", "audio/wav",
                    voice);

            String key = "runs/" + runId + "/steps/7/voice.wav";
            verify(context.getBean(S3MediaStore.class)).put("flowcortex-uploads", key, "audio/wav", voice);
            assertThat(stored).isEqualTo(new MediaOutput("voice.wav", "flowcortex-uploads", key, "audio/wav", 3L,
                    null));
            assertThat(output.getAll()).contains("flowcortex-uploads", key, "bytes=3");
        });
    }

    @Test
    void aRunObjectIsCopiedServerSideIntoTheStepsFirstAttemptUntaggedAndDescribedFromTheCopy() {
        runner.run(context -> {
            UUID runId = UUID.randomUUID();
            S3MediaStore store = context.getBean(S3MediaStore.class);
            String target = "runs/" + runId + "/steps/1/attempts/1/video";
            when(store.head("flowcortex-media", target))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(4_096L, "video/mp4")));

            MediaOutput copied = context.getBean(MediaJobs.class).copyRunObject(runId, 1,
                    new MediaJobInput("media", "flowcortex-media", "runs/" + runId + "/inputs/media"), "video");

            verify(store).copyWithoutTags("flowcortex-media", "runs/" + runId + "/inputs/media", "flowcortex-media",
                    target);
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString());
            verify(store, never()).copy(any(), any(), any(), any(), any());
            assertThat(copied).isEqualTo(new MediaOutput("video", "flowcortex-media", target, "video/mp4", 4_096L,
                    null));
        });
    }

    @Test
    void aRunObjectWhoseSourceIsOutsideTheRunOrNotInTheMediaBucketIsRefusedAndNothingIsCopied() {
        runner.run(context -> {
            UUID runId = UUID.randomUUID();
            MediaJobs jobs = context.getBean(MediaJobs.class);
            for (MediaJobInput source : List.of(
                    new MediaJobInput("media", "flowcortex-media", "runs/" + UUID.randomUUID() + "/inputs/media"),
                    new MediaJobInput("media", "flowcortex-media", "runs/" + runId + "/../other/inputs/media"),
                    new MediaJobInput("media", "flowcortex-media", "runs/" + runId + "/"),
                    new MediaJobInput("media", "flowcortex-uploads", "runs/" + runId + "/inputs/media"))) {
                assertThatThrownBy(() -> jobs.copyRunObject(runId, 1, source, "video"))
                        .as(source.toString()).isInstanceOf(IllegalArgumentException.class);
            }
            assertThatThrownBy(() -> jobs.copyRunObject(runId, 1,
                    new MediaJobInput("media", "flowcortex-media", "runs/" + runId + "/inputs/media"), "../video"))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(context.getBean(S3MediaStore.class), never()).copyWithoutTags(any(), any(), any(), any());
        });
    }

    @Test
    void aCopyTheStoreRefusesOrCannotDescribeSurfacesAsStoreUnavailableNamingTheObjectOnlyInTheLog(
            CapturedOutput output) {
        runner.run(context -> {
            UUID runId = UUID.randomUUID();
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaJobs jobs = context.getBean(MediaJobs.class);
            MediaJobInput source = new MediaJobInput("media", "flowcortex-media",
                    "runs/" + runId + "/inputs/media");
            org.mockito.Mockito.doThrow(SdkException.builder().message("connection refused").build())
                    .when(store).copyWithoutTags(anyString(), anyString(), anyString(), anyString());

            assertThatThrownBy(() -> jobs.copyRunObject(runId, 1, source, "video"))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCauseInstanceOf(SdkException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("flowcortex-media", "runs/"));
            assertThat(output.getAll()).contains("WARN").contains("runs/" + runId + "/steps/1/attempts/1/video",
                    "connection refused");

            org.mockito.Mockito.doThrow(new IllegalStateException(
                    "The object store denied copying flowcortex-media/runs/x to flowcortex-media/runs/y"))
                    .when(store).copyWithoutTags(anyString(), anyString(), anyString(), anyString());
            assertThatThrownBy(() -> jobs.copyRunObject(runId, 1, source, "video"))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCauseInstanceOf(IllegalStateException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("flowcortex-media", "runs/"));

            org.mockito.Mockito.doNothing().when(store)
                    .copyWithoutTags(anyString(), anyString(), anyString(), anyString());
            when(store.head(anyString(), anyString())).thenReturn(Optional.empty());
            assertThatThrownBy(() -> jobs.copyRunObject(runId, 1, source, "video"))
                    .isInstanceOf(MediaStoreUnavailableException.class);
        });
    }

    @Test
    void onlyTheMediaBucketIsDownloadable() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThat(jobs.isDownloadable("flowcortex-media")).isTrue();
            assertThat(jobs.isDownloadable("flowcortex-uploads")).isFalse();
            assertThat(jobs.isDownloadable(null)).isFalse();
        });
    }

    @Test
    void openDownloadableRefusesAnotherBucket() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).openDownloadable("flowcortex-uploads", "u/up"))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(store, never()).open(any(), any());
        });
    }

    @Test
    void openDownloadableServesTheMediaBucketObjectAndAStoreFailureIsUnavailable() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            java.io.InputStream bytes = new java.io.ByteArrayInputStream(new byte[] {1});
            when(store.open("flowcortex-media", "runs/r/steps/1/a.wav")).thenReturn(bytes);
            when(store.open("flowcortex-media", "runs/r/steps/1/b.wav"))
                    .thenThrow(SdkException.builder().message("connection refused").build());
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThat(jobs.openDownloadable("flowcortex-media", "runs/r/steps/1/a.wav")).isSameAs(bytes);
            assertThatThrownBy(() -> jobs.openDownloadable("flowcortex-media", "runs/r/steps/1/b.wav"))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCauseInstanceOf(SdkException.class);
        });
    }

    @Test
    void aRunObjectTheStoreRefusesSurfacesAsStoreUnavailableNamingTheObjectOnlyInTheLog(CapturedOutput output) {
        runner.run(context -> {
            org.mockito.Mockito.doThrow(SdkException.builder().message("connection refused").build())
                    .when(context.getBean(S3MediaStore.class)).put(anyString(), anyString(), anyString(), any());
            UUID runId = UUID.randomUUID();

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).putRunObject(runId, 7,
                    "voice.wav", "audio/wav", new byte[] {1}))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCauseInstanceOf(SdkException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("flowcortex-uploads", "runs/",
                            "voice.wav"));
            assertThat(output.getAll()).contains("WARN").contains("flowcortex-uploads",
                    "runs/" + runId + "/steps/7/voice.wav", "connection refused");
        });
    }

    @Test
    void aRunObjectNameThatIsNotAPlainFileNameIsRefusedAndNothingIsWritten() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            for (String name : List.of("../voice.wav", "a/b.wav", "")) {
                assertThatThrownBy(() -> jobs.putRunObject(UUID.randomUUID(), 7, name, "audio/wav", new byte[] {1}))
                        .as(name).isInstanceOf(IllegalArgumentException.class);
            }
            verify(context.getBean(S3MediaStore.class), never()).put(any(), any(), any(), any());
        });
    }

    @Test
    void aStepOutputIsWrittenUnderItsAttemptInTheMediaBucketAndDescribedLikeAWorkerOutput(CapturedOutput output) {
        runner.run(context -> {
            UUID runId = UUID.randomUUID();
            byte[] image = {1, 2, 3};

            MediaOutput stored = context.getBean(MediaJobs.class).putStepOutput(runId, 4, 1, "image-1.png",
                    "image/png", image);

            String key = MediaJob.outputPrefix(runId, 4, 1) + "image-1.png";
            verify(context.getBean(S3MediaStore.class)).put("flowcortex-media", key, "image/png", image);
            assertThat(stored).isEqualTo(new MediaOutput("image-1.png", "flowcortex-media", key, "image/png", 3L,
                    null));
            assertThat(output.getAll()).contains("flowcortex-media", key, "bytes=3");
        });
    }

    @Test
    void aSecondAttemptWritesAKeyThatDiffersFromTheFirstAndLeavesTheFirstAlone() {
        runner.run(context -> {
            UUID runId = UUID.randomUUID();
            MediaJobs jobs = context.getBean(MediaJobs.class);

            MediaOutput first = jobs.putStepOutput(runId, 4, 1, "image-1.png", "image/png", new byte[] {1});
            MediaOutput second = jobs.putStepOutput(runId, 4, 2, "image-1.png", "image/png", new byte[] {2});

            assertThat(first.objectKey()).isEqualTo("runs/" + runId + "/steps/4/attempts/1/image-1.png");
            assertThat(second.objectKey()).isEqualTo("runs/" + runId + "/steps/4/attempts/2/image-1.png");
        });
    }

    @Test
    void aStepOutputWithAnUnsafeNameAnAttemptBelowOneOrNoBytesIsRefusedAndNothingIsWritten() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            UUID runId = UUID.randomUUID();
            for (String name : List.of("../x", "a/b", "")) {
                assertThatThrownBy(() -> jobs.putStepOutput(runId, 4, 1, name, "image/png", new byte[] {1}))
                        .as(name).isInstanceOf(IllegalArgumentException.class);
            }
            assertThatThrownBy(() -> jobs.putStepOutput(runId, 4, 0, "image-1.png", "image/png", new byte[] {1}))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> jobs.putStepOutput(runId, 4, 1, "image-1.png", "image/png", new byte[0]))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(context.getBean(S3MediaStore.class), never()).put(any(), any(), any(), any());
        });
    }

    @Test
    void aStepOutputTheStoreRefusesSurfacesAsStoreUnavailableNamingTheObjectOnlyInTheLog(CapturedOutput output) {
        runner.run(context -> {
            org.mockito.Mockito.doThrow(SdkException.builder().message("connection refused").build())
                    .when(context.getBean(S3MediaStore.class)).put(anyString(), anyString(), anyString(), any());
            UUID runId = UUID.randomUUID();

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).putStepOutput(runId, 4, 1, "image-1.png",
                    "image/png", new byte[] {1}))
                    .isInstanceOf(MediaStoreUnavailableException.class)
                    .hasCauseInstanceOf(SdkException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("flowcortex-media", "runs/",
                            "image-1.png"));
            assertThat(output.getAll()).contains("WARN").contains("runs/" + runId + "/steps/4/attempts/1/image-1.png",
                    "connection refused");
        });
    }

    @Test
    void anUploadOfNoBytesOrMoreThanTheMaximumIsRefusedWithTheSizeSentence() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            for (long size : new long[] {0L, 524_288_001L}) {
                assertThatThrownBy(() -> jobs.prepareUpload(UploadPurpose.RUN_INPUT, UUID.randomUUID(), "clip.mp4", size))
                        .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                            assertThat(e.field()).isEqualTo("size");
                            assertThat(english(e.detail())).isEqualTo(SIZE_SENTENCE);
                        });
            }
            verify(context.getBean(S3MediaStore.class), never()).presignPut(any(), any(), any(), anyLong(), any());
        });
    }

    @Test
    void eachKindIsCappedAtItsOwnSizeAndExactlyTheCapIsGranted() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            when(store.presignPut(anyString(), anyString(), anyString(), anyLong(), any())).thenReturn(signed());
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThat(jobs.prepareUpload(UploadPurpose.RUN_INPUT, UUID.randomUUID(), "voice.wav", 104_857_600L)
                    .maxBytes()).isEqualTo(104_857_600L);
            assertThat(jobs.prepareUpload(UploadPurpose.RUN_INPUT, UUID.randomUUID(), "photo.png", 10_485_760L)
                    .maxBytes()).isEqualTo(10_485_760L);
            assertThatThrownBy(() -> jobs.prepareUpload(UploadPurpose.RUN_INPUT, UUID.randomUUID(), "voice.wav",
                    104_857_601L))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("size");
                        assertThat(english(e.detail())).isEqualTo(AUDIO_SIZE_SENTENCE);
                    });
            assertThatThrownBy(() -> jobs.prepareUpload(UploadPurpose.RUN_INPUT, UUID.randomUUID(), "photo.png",
                    10_485_761L))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(english(e.detail())).isEqualTo(IMAGE_SIZE_SENTENCE));
        });
    }

    @Test
    void anUploadOutsideTheAllowlistIsRefusedWithTheTypeSentence() {
        runner.run(context -> {
            MediaJobs jobs = context.getBean(MediaJobs.class);
            for (String fileName : new String[] {"notes.txt", "no-extension", "archive.mp4.exe"}) {
                assertThatThrownBy(() -> jobs.prepareUpload(UploadPurpose.RUN_INPUT, UUID.randomUUID(), fileName, 16L))
                        .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                            assertThat(e.field()).isEqualTo("fileName");
                            assertThat(english(e.detail())).isEqualTo(TYPE_SENTENCE);
                        });
            }
        });
    }

    @Test
    void aStoredUploadResolvesToTheObjectAtTheCallersKeyWithoutReadingItsContent() {
        runner.run(context -> {
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            S3MediaStore store = context.getBean(S3MediaStore.class);
            when(store.head("flowcortex-uploads", ownerId + "/" + uploadId))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "video/mp4")));

            assertThat(context.getBean(MediaJobs.class).resolveUpload(ownerId, uploadId))
                    .isEqualTo(new MediaAssetInput(uploadId,
                            new MediaJobInput("media", "flowcortex-uploads", ownerId + "/" + uploadId)));
            verify(store, never()).readPrefix(anyString(), anyString(), anyInt());
        });
    }

    @Test
    void withTheContentCheckOffTheCopyIsMadeWithoutReadingItsFirstBytes() {
        runner.withPropertyValues("flowcortex.media.upload.content-check.enabled=false").run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID runId = UUID.randomUUID();
            UUID assetId = UUID.randomUUID();
            givenRegistered(context, assetId, "video");

            List<MediaAssetInput> copies = context.getBean(MediaJobs.class).copyRunInputs(runId,
                    List.of(new MediaAssetInput(assetId, new MediaJobInput("media", "flowcortex-uploads", "o/u"))));

            assertThat(copies).singleElement().extracting(input -> input.input().objectKey())
                    .isEqualTo("runs/" + runId + "/inputs/media");
            verify(store, never()).readPrefix(anyString(), anyString(), anyInt());
        });
    }

    @Test
    void imageUploadsResolveInRequestOrderWithStableBindingKeys() {
        runner.run(context -> {
            UUID ownerId = UUID.randomUUID();
            List<UUID> uploadIds = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            when(context.getBean(S3MediaStore.class).head(eq("flowcortex-uploads"), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png", "etag")));

            List<MediaAssetInput> inputs = context.getBean(MediaJobs.class).resolveImageUploads(UploadPurpose.RUN_INPUT,
                    ownerId, uploadIds);

            assertThat(inputs).extracting(MediaAssetInput::assetId).containsExactlyElementsOf(uploadIds);
            assertThat(inputs).extracting(input -> input.input().key())
                    .containsExactly("image_1", "image_2", "image_3");
        });
    }

    @Test
    void duplicateOrTooManyImageUploadsAreRejectedBeforeObjectStoreAccess() {
        runner.run(context -> {
            UUID repeated = UUID.randomUUID();
            MediaJobs jobs = context.getBean(MediaJobs.class);

            assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, UUID.randomUUID(),
                    List.of(repeated, repeated)))
                    .isInstanceOf(UploadRejectedException.class);
            assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, UUID.randomUUID(),
                    java.util.stream.IntStream.range(0, 11).mapToObj(ignored -> UUID.randomUUID()).toList()))
                    .isInstanceOf(UploadRejectedException.class);
            verify(context.getBean(S3MediaStore.class), never()).head(anyString(), anyString());
        });
    }

    @Test
    void aProductImageLargerThanTenMegabytesIsRejectedWithoutRegistration() {
        runner.run(context -> {
            when(context.getBean(S3MediaStore.class).head(anyString(), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(10L * 1024 * 1024 + 1, "image/png")));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .resolveImageUploads(UploadPurpose.RUN_INPUT, UUID.randomUUID(), List.of(UUID.randomUUID())))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo(IMAGE_SIZE_SENTENCE);
                    });
            verify(context.getBean(MediaAssetRepository.class), never()).save(any());
        });
    }

    @Test
    void aMissingUploadIsRefusedWithUploadTheFileAgain() {
        runner.run(context -> {
            when(context.getBean(S3MediaStore.class).head(anyString(), anyString())).thenReturn(Optional.empty());

            assertThatThrownBy(() -> context.getBean(MediaJobs.class).resolveUpload(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo("Upload the file again");
                    });
        });
    }

    @Test
    void anAssetAlreadyRegisteredToAnotherOwnerIsHiddenAsMissing() {
        runner.run(context -> {
            UUID uploadId = UUID.randomUUID();
            UUID firstOwner = UUID.randomUUID();
            MediaAsset existing = new MediaAsset(uploadId, firstOwner, SPACE_ID, "image", "flowcortex-uploads",
                    firstOwner + "/" + uploadId, "image/png", 16L, "etag", Instant.now());
            when(context.getBean(MediaAssetRepository.class).findById(uploadId)).thenReturn(Optional.of(existing));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .resolveImageUploads(UploadPurpose.RUN_INPUT, UUID.randomUUID(), List.of(uploadId)))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo("Upload the file again");
                    });
            verify(context.getBean(S3MediaStore.class), never()).head(anyString(), anyString());
        });
    }

    @Test
    void anUploadRegisteredByAnotherCallMeanwhileIsReadBack() {
        runner.run(context -> {
            MediaAssetRepository repository = context.getBean(MediaAssetRepository.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            when(context.getBean(S3MediaStore.class).head(anyString(), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            MediaAsset winner = new MediaAsset(uploadId, ownerId, SPACE_ID, "image", "flowcortex-uploads",
                    ownerId + "/" + uploadId, "image/png", 16L, null, Instant.now());
            when(repository.findById(uploadId)).thenReturn(Optional.empty(), Optional.of(winner));

            context.getBean(MediaJobs.class)
                    .resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of(uploadId));

            verify(repository).insertIfAbsent(eq(uploadId), eq(ownerId), any(), eq("image"), eq("flowcortex-uploads"),
                    eq(ownerId + "/" + uploadId), eq("image/png"), eq(16L), any(), any());
            verify(repository).save(winner);
        });
    }

    @Test
    void anUploadAnotherOwnerRegisteredMeanwhileIsHiddenAsMissing() {
        runner.run(context -> {
            MediaAssetRepository repository = context.getBean(MediaAssetRepository.class);
            UUID uploadId = UUID.randomUUID();
            UUID other = UUID.randomUUID();
            when(context.getBean(S3MediaStore.class).head(anyString(), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));
            when(repository.findById(uploadId)).thenReturn(Optional.empty(), Optional.of(new MediaAsset(uploadId, other,
                    SPACE_ID, "image", "flowcortex-uploads", other + "/" + uploadId, "image/png", 16L, null,
                    Instant.now())));

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .resolveImageUploads(UploadPurpose.RUN_INPUT, UUID.randomUUID(), List.of(uploadId)))
                    .isInstanceOfSatisfying(UploadRejectedException.class,
                            e -> assertThat(english(e.detail())).isEqualTo("Upload the file again"));
            verify(repository, never()).save(any());
        });
    }

    @Test
    void aStoredObjectOverTheMaximumOrOfAnotherTypeIsRefusedNamingTheLimit() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaJobs jobs = context.getBean(MediaJobs.class);
            when(store.head(anyString(), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(524_288_001L, "video/mp4")))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "text/plain")));

            assertThatThrownBy(() -> jobs.resolveUpload(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo(SIZE_SENTENCE);
                    });
            assertThatThrownBy(() -> jobs.resolveUpload(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo(MEDIA_TYPE_SENTENCE);
                    });
            verify(store, org.mockito.Mockito.times(2)).head(eq("flowcortex-uploads"), anyString());
        });
    }

    @Test
    void anImageIsRefusedAsTheInputOfAMediaCapabilityButStillAcceptedAsAProductImage() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            MediaJobs jobs = context.getBean(MediaJobs.class);
            when(store.head(anyString(), anyString()))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/jpeg")))
                    .thenReturn(Optional.of(new S3MediaStore.StoredObject(16L, "image/png")));

            assertThatThrownBy(() -> jobs.resolveUpload(UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(english(e.detail())).isEqualTo(MEDIA_TYPE_SENTENCE);
                    });
            assertThat(jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, UUID.randomUUID(),
                    List.of(UUID.randomUUID()))).hasSize(1);
            verify(context.getBean(MediaAssetRepository.class), org.mockito.Mockito.times(1)).save(any());
        });
    }

    @Test
    void s3CredentialsNeverAppearInToString() {
        runner.run(context -> assertThat(context.getBean(MediaProperties.class).toString())
                .doesNotContain("backend-secret-value")
                .doesNotContain("backend-key"));
    }

    private static final String DOCX_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static byte[] zipOf(String... names) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(bytes)) {
            for (String name : names) {
                out.putNextEntry(new java.util.zip.ZipEntry(name));
                out.closeEntry();
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void givenLibraryUpload(S3MediaStore store, String uploadKey, long size, String type) {
        when(store.head("flowcortex-uploads", uploadKey))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(size, type)));
    }

    @Test
    void aLibraryImageIsHardenedWrittenPendingAndContentChecked() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            UUID assetId = UUID.randomUUID();
            String uploadKey = "library-asset/" + ownerId + "/" + uploadId;
            byte[] original = pngWithText(40, 30, "GPS 10.77,106.69");
            givenLibraryUpload(store, uploadKey, original.length, "image/png");
            givenUploadBytes(context, uploadKey, original);
            String key = "drive/" + SPACE_ID + "/" + assetId;
            when(store.readPrefix("flowcortex-media", key, 16)).thenReturn(Optional.of(PNG_PREFIX));

            StoredDriveFile kept = context.getBean(MediaJobs.class)
                    .keepLibraryFile(ownerId, uploadId, SPACE_ID, assetId);

            assertThat(kept).isEqualTo(new StoredDriveFile("flowcortex-media", key, assetId + ".png", "image/png",
                    png(40, 30).length, "image"));
            verify(store).put("flowcortex-media", key, "image/png", png(40, 30), "drive-pending");
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void aLibraryVideoAndAudioAreCopiedPendingAndSignatureCheckedEvenWithTheContentCheckOff() {
        runner.withPropertyValues("flowcortex.media.upload.content-check.enabled=false").run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            for (String type : List.of("video/mp4", "audio/mpeg")) {
                UUID uploadId = UUID.randomUUID();
                UUID assetId = UUID.randomUUID();
                String uploadKey = "library-asset/" + ownerId + "/" + uploadId;
                String key = "drive/" + SPACE_ID + "/" + assetId;
                givenLibraryUpload(store, uploadKey, 4096L, type);
                byte[] prefix = type.startsWith("video") ? MP4_PREFIX : new byte[] {'I', 'D', '3', 0};
                when(store.readPrefix("flowcortex-media", key, 16)).thenReturn(Optional.of(prefix));

                StoredDriveFile kept = context.getBean(MediaJobs.class)
                        .keepLibraryFile(ownerId, uploadId, SPACE_ID, assetId);

                assertThat(kept.mimeType()).isEqualTo(type);
                assertThat(kept.objectKey()).isEqualTo(key);
                verify(store).copy("flowcortex-uploads", uploadKey, "flowcortex-media", key, "drive-pending");

                UUID refusedId = UUID.randomUUID();
                String refusedKey = "drive/" + SPACE_ID + "/" + refusedId;
                when(store.readPrefix("flowcortex-media", refusedKey, 16)).thenReturn(Optional.of(PNG_PREFIX));
                assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                        .keepLibraryFile(ownerId, uploadId, SPACE_ID, refusedId))
                        .isInstanceOfSatisfying(UploadRejectedException.class,
                                e -> assertThat(e.field()).isEqualTo("uploadId"));
                verify(store, never()).retag(anyString(), anyString(), anyString());
            }
        });
    }

    @Test
    void aLibraryDocumentIsKeptWhenItsArchiveMatchesItsName() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            UUID assetId = UUID.randomUUID();
            String uploadKey = "library-asset/" + ownerId + "/" + uploadId;
            String key = "drive/" + SPACE_ID + "/" + assetId;
            byte[] docx = zipOf("[Content_Types].xml", "word/document.xml");
            givenLibraryUpload(store, uploadKey, docx.length, DOCX_TYPE);
            when(store.read(eq("flowcortex-media"), eq(key), anyInt())).thenReturn(docx);

            StoredDriveFile kept = context.getBean(MediaJobs.class)
                    .keepLibraryFile(ownerId, uploadId, SPACE_ID, assetId);

            assertThat(kept).isEqualTo(new StoredDriveFile("flowcortex-media", key, assetId + ".docx", DOCX_TYPE,
                    docx.length, "document"));
            verify(store).copy("flowcortex-uploads", uploadKey, "flowcortex-media", key, "drive-pending");
        });
    }

    @Test
    void aLibraryDocumentOfAnotherTypeIsRefusedAndStaysPending() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            String uploadKey = "library-asset/" + ownerId + "/" + uploadId;
            byte[] zip = zipOf("notes.txt");
            givenLibraryUpload(store, uploadKey, zip.length, DOCX_TYPE);
            when(store.read(eq("flowcortex-media"), anyString(), anyInt())).thenReturn(zip);

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepLibraryFile(ownerId, uploadId, SPACE_ID, UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(e.detail().code()).isEqualTo("upload.documentMismatch");
                        assertThat(e.detail().args()).containsExactly("DOCX");
                    });
            verify(store, never()).retag(anyString(), anyString(), anyString());
        });
    }

    @Test
    void aLibraryUploadThatIsMissingOrAnotherMembersIsRefusedBeforeAnyCopy() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepLibraryFile(UUID.randomUUID(), UUID.randomUUID(), SPACE_ID, UUID.randomUUID()))
                    .isInstanceOfSatisfying(UploadRejectedException.class, e -> {
                        assertThat(e.field()).isEqualTo("uploadId");
                        assertThat(e.detail().code()).isEqualTo("upload.again");
                    });
            verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void aLibraryFileIsReportedUnavailableWhenTheStoreFailsOrMediaIsOff() {
        runner.run(context -> {
            S3MediaStore store = context.getBean(S3MediaStore.class);
            UUID ownerId = UUID.randomUUID();
            UUID uploadId = UUID.randomUUID();
            givenLibraryUpload(store, "library-asset/" + ownerId + "/" + uploadId, 16L, "video/mp4");
            doThrow(ApiCallTimeoutException.create(1000L)).when(store)
                    .copy(anyString(), anyString(), anyString(), anyString(), anyString());

            assertThatThrownBy(() -> context.getBean(MediaJobs.class)
                    .keepLibraryFile(ownerId, uploadId, SPACE_ID, UUID.randomUUID()))
                    .isInstanceOf(MediaStoreUnavailableException.class);
        });
        runner.withPropertyValues("flowcortex.media.enabled=false").run(context -> assertThatThrownBy(() ->
                context.getBean(MediaJobs.class)
                        .keepLibraryFile(UUID.randomUUID(), UUID.randomUUID(), SPACE_ID, UUID.randomUUID()))
                .isInstanceOf(MediaStoreUnavailableException.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TestConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return new NoResourceTransactionManager();
        }

        @Bean
        EventCapture eventCapture() {
            return new EventCapture();
        }

        @Bean
        S3MediaStore mediaStore() {
            return mock(S3MediaStore.class);
        }

        @Bean
        MediaAssetRepository mediaAssetRepository() {
            return mock(MediaAssetRepository.class);
        }

        @Bean
        MediaAssetBindingRepository mediaAssetBindingRepository() {
            return mock(MediaAssetBindingRepository.class);
        }

        @Bean
        PersonalSpaces personalSpaces() {
            return ownerId -> SPACE_ID;
        }
    }

    static class EventCapture {

        final List<MediaJobRequested> events = new ArrayList<>();
        final List<Boolean> publishedInTransaction = new ArrayList<>();
        final List<ProviderJobRequested> providerEvents = new ArrayList<>();
        final List<RunInputsBound> inputsBound = new ArrayList<>();

        @EventListener
        void on(RunInputsBound event) {
            inputsBound.add(event);
        }

        @EventListener
        void on(MediaJobRequested event) {
            events.add(event);
            publishedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
        }

        @EventListener
        void on(ProviderJobRequested event) {
            providerEvents.add(event);
        }
    }

    /**
     * Opens real transaction boundaries without a database behind them. A participant's failure
     * marks the shared transaction rollback-only, so committing the outer one then throws
     * {@code UnexpectedRollbackException}, as it would with JPA.
     */
    static class NoResourceTransactionManager extends AbstractPlatformTransactionManager {

        static final class Tx implements SmartTransactionObject {

            private boolean rollbackOnly;

            @Override
            public boolean isRollbackOnly() {
                return rollbackOnly;
            }

            @Override
            public void flush() {
                // nothing buffered
            }
        }

        @Override
        protected Object doGetTransaction() {
            Object bound = TransactionSynchronizationManager.getResource(this);
            return bound != null ? bound : new Tx();
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return TransactionSynchronizationManager.hasResource(this);
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            TransactionSynchronizationManager.bindResource(this, transaction);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            // no resource to commit
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            // no resource to roll back
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((Tx) status.getTransaction()).rollbackOnly = true;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            TransactionSynchronizationManager.unbindResourceIfPossible(this);
        }
    }
}

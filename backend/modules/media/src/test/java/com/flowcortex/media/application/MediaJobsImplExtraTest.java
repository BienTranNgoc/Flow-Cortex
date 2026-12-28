package com.flowcortex.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaCapability;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaLimits;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.RunInput;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.media.api.provider.ProviderJob;
import com.flowcortex.media.domain.MediaAsset;
import com.flowcortex.media.domain.MediaAssetBinding;
import com.flowcortex.media.infrastructure.MediaAssetBindingRepository;
import com.flowcortex.media.infrastructure.MediaAssetRepository;
import com.flowcortex.media.infrastructure.S3MediaStore;
import com.flowcortex.space.api.PersonalSpaces;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import software.amazon.awssdk.services.s3.model.S3Exception;

class MediaJobsImplExtraTest {

    private static final String MEDIA_BUCKET = "flowcortex-media";
    private static final String UPLOAD_BUCKET = "flowcortex-uploads";
    private static final byte[] VALID_JPEG_HEADER = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};

    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final S3MediaStore store = mock(S3MediaStore.class);
    private final MediaAssetRepository assets = mock(MediaAssetRepository.class);
    private final MediaAssetBindingRepository bindings = mock(MediaAssetBindingRepository.class);
    private final PersonalSpaces personalSpaces = mock(PersonalSpaces.class);
    private ValidatorFactory validation;
    private MediaJobsImpl jobs;

    @BeforeEach
    void setUp() {
        validation = Validation.buildDefaultValidatorFactory();
        Map<String, Duration> maxRuntime = Arrays.stream(MediaCapability.values())
                .collect(Collectors.toMap(MediaCapability::value, c -> Duration.ofMinutes(5)));
        MediaProperties props = new MediaProperties(
                true, Duration.ofMinutes(30), maxRuntime,
                Duration.ofMinutes(20), Duration.ofMinutes(2), Duration.ofMinutes(5),
                Duration.ofMinutes(10), Duration.ofMinutes(15), Duration.ofMinutes(15),
                new MediaProperties.Upload(500_000_000L, 100_000_000L, 10_000_000L,
                        List.of("mp4", "mp3"), List.of("jpg", "png", "webp"),
                        Duration.ofMinutes(15), new MediaProperties.Upload.ContentCheck(true)),
                new MediaProperties.S3("http://minio:9000", "http://localhost:9000", "us-east-1", true,
                        UPLOAD_BUCKET, MEDIA_BUCKET, "key", "secret",
                        Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofMinutes(2)));
        jobs = new MediaJobsImpl(events, validation.getValidator(), props, store, assets, bindings, personalSpaces);
    }

    @AfterEach
    void tearDown() {
        validation.close();
    }

    private static ProviderJob providerJob(String capability, Map<String, Object> params) {
        UUID runId = UUID.randomUUID();
        return new ProviderJob("1", UUID.randomUUID(), runId, runId, 1, capability, params, List.of(),
                "runs/" + runId + "/steps/1/attempts/1/", 1, 60, Instant.now());
    }

    @Test
    void aFilmPictureExpiresUntilItIsKeptAndAgainOnceItIsReleased() {
        UUID owner = UUID.randomUUID();
        UUID space = UUID.randomUUID();
        UUID picture = UUID.randomUUID();
        String key = "content/film/" + picture;
        when(personalSpaces.personalSpaceOf(owner)).thenReturn(space);
        when(store.head(MEDIA_BUCKET, key)).thenReturn(Optional.empty())
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(3L, "image/png", "sum")));

        jobs.putFilmPicture(picture, new CheckedUploadImage("image/png", new byte[] {1, 2, 3}, "f"));
        verify(store).put(MEDIA_BUCKET, key, "image/png", new byte[] {1, 2, 3}, "content-pending");

        assertThat(jobs.keepFilmPicture(owner, picture)).isFalse();
        verify(store, never()).retag(anyString(), anyString(), anyString());

        assertThat(jobs.keepFilmPicture(owner, picture)).isTrue();
        verify(assets).insertIfAbsent(eq(picture), eq(owner), eq(space), eq("image"), eq(MEDIA_BUCKET), eq(key),
                eq("image/png"), eq(3L), eq("sum"), any());
        verify(store).retag(MEDIA_BUCKET, key, "content");

        jobs.releaseFilmPicture(picture);
        verify(store).retag(MEDIA_BUCKET, key, "content-pending");
    }

    @Test
    void aFilmPictureIsLookedUpWithItsOwner() {
        UUID owner = UUID.randomUUID();
        UUID picture = UUID.randomUUID();

        assertThat(jobs.filmPicture(owner, picture)).isEmpty();

        verify(assets).findByOwnerIdAndBucketAndObjectKey(owner, MEDIA_BUCKET, "content/film/" + picture);
    }

    private static final byte[] SOUND = {'I', 'D', '3', 4, 0, 0, 0, 0, 0, 0};
    private static final byte[] TEXT = "not a song at all".getBytes(StandardCharsets.UTF_8);

    @Test
    void anUploadIsTakenAsMusicOnlyWhenItsTypeSizeAndFirstBytesAreThoseOfASound() {
        UUID owner = UUID.randomUUID();
        UUID upload = UUID.randomUUID();
        String key = owner + "/" + upload;
        when(store.readPrefix(eq(UPLOAD_BUCKET), eq(key), anyInt())).thenReturn(Optional.of(SOUND));
        when(store.head(UPLOAD_BUCKET, key)).thenReturn(Optional.empty())
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(10L, "video/mp4")))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(0L, "audio/mpeg")))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(100_000_001L, "audio/mpeg")))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(100_000_000L, "audio/mpeg")));

        for (int refused = 0; refused < 4; refused++) {
            assertThatThrownBy(() -> jobs.inspectRunSound(owner, upload))
                    .isInstanceOf(UploadRejectedException.class);
        }
        jobs.inspectRunSound(owner, upload);

        when(store.readPrefix(eq(UPLOAD_BUCKET), eq(key), anyInt())).thenReturn(Optional.of(TEXT));
        assertThatThrownBy(() -> jobs.inspectRunSound(owner, upload)).isInstanceOf(UploadRejectedException.class);
        verify(store, never()).copy(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void aFilmsMusicIsCopiedToExpireCheckedAgainAndKeptAsASound() {
        UUID owner = UUID.randomUUID();
        UUID space = UUID.randomUUID();
        UUID upload = UUID.randomUUID();
        UUID music = UUID.randomUUID();
        String key = "content/film/" + music;
        when(personalSpaces.personalSpaceOf(owner)).thenReturn(space);
        when(store.readPrefix(eq(MEDIA_BUCKET), eq(key), anyInt())).thenReturn(Optional.of(TEXT))
                .thenReturn(Optional.of(SOUND));
        when(store.head(MEDIA_BUCKET, key))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(9L, "audio/mpeg", "sum")));

        assertThatThrownBy(() -> jobs.copyFilmMusic(owner, upload, music))
                .isInstanceOf(UploadRejectedException.class);
        jobs.copyFilmMusic(owner, upload, music);
        verify(store, times(2)).copy(UPLOAD_BUCKET, owner + "/" + upload, MEDIA_BUCKET, key, "content-pending");
        verify(store, never()).retag(anyString(), anyString(), anyString());

        assertThat(jobs.keepFilmPicture(owner, music)).isTrue();
        verify(assets).insertIfAbsent(eq(music), eq(owner), eq(space), eq("audio"), eq(MEDIA_BUCKET), eq(key),
                eq("audio/mpeg"), eq(9L), eq("sum"), any());
        verify(store).retag(MEDIA_BUCKET, key, "content");
    }

    @Test
    void musicThatIsGoneOrDeniedCannotBeHadNorByAnotherMemberAndAStoreThatFailsSaysNeither() {
        UUID owner = UUID.randomUUID();
        UUID music = UUID.randomUUID();
        String key = "content/film/" + music;
        MediaAsset kept = new MediaAsset(music, owner, UUID.randomUUID(), "audio", MEDIA_BUCKET, key, "audio/mpeg",
                9L, null, Instant.now());
        when(assets.findByOwnerIdAndBucketAndObjectKey(owner, MEDIA_BUCKET, key)).thenReturn(Optional.of(kept));
        when(store.readPrefix(eq(MEDIA_BUCKET), eq(key), anyInt())).thenReturn(Optional.of(SOUND))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(TEXT))
                .thenThrow(S3Exception.builder().statusCode(403).build())
                .thenThrow(S3Exception.builder().statusCode(503).build());

        assertThat(jobs.hasFilmMusic(UUID.randomUUID(), music)).isFalse();
        assertThat(jobs.hasFilmMusic(owner, music)).isTrue();
        for (int lost = 0; lost < 3; lost++) {
            assertThat(jobs.hasFilmMusic(owner, music)).isFalse();
        }
        assertThatThrownBy(() -> jobs.hasFilmMusic(owner, music)).isInstanceOf(S3Exception.class);
    }

    @Test
    void aStoredImageIsReadFromTheMediaBucketOnlyAndAMissingOneIsRefused() {
        String key = "somebody/file";

        assertThatThrownBy(() -> jobs.inspectStoredImage(UPLOAD_BUCKET, key))
                .isInstanceOf(UploadRejectedException.class);
        verify(store, never()).head(anyString(), anyString());

        when(store.head(MEDIA_BUCKET, key)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> jobs.inspectStoredImage(MEDIA_BUCKET, key))
                .isInstanceOf(UploadRejectedException.class);
        verify(store).head(MEDIA_BUCKET, key);
    }

    @Test
    void aSoundThatIsMissingOrDeniedCannotBeHadAndAStoreThatFailsSaysNeither() {
        String key = "content/film-music/calm-a.mp3";
        when(store.head(MEDIA_BUCKET, key))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(4L, "audio/mpeg")))
                .thenReturn(Optional.empty())
                .thenThrow(S3Exception.builder().statusCode(403).build())
                .thenThrow(S3Exception.builder().statusCode(503).build());

        assertThat(jobs.hasStockSound(key)).isTrue();
        assertThat(jobs.hasStockSound(key)).isFalse();
        assertThat(jobs.hasStockSound(key)).isFalse();
        assertThatThrownBy(() -> jobs.hasStockSound(key)).isInstanceOf(S3Exception.class);
        assertThatThrownBy(() -> jobs.hasStockSound("runs/x/inputs/music"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void enqueueProviderValidatesAllCapabilitiesAndRejectsInvalidParams() {
        UUID rev = UUID.randomUUID();
        jobs.enqueueProvider(providerJob("generate_script", Map.of(
                "profile", "product_ad_v1",
                "payload", Map.of("productName", "Phone", "description", "Fast"))));
        jobs.enqueueProvider(providerJob("generate_storyboard", Map.of(
                "profile", "product_ad_storyboard_v1",
                "payload", Map.of("script", "Hello", "sourceRevisionId", rev.toString()))));
        jobs.enqueueProvider(providerJob("generate_speech", Map.of(
                "profile", "vi_voice_v1",
                "payload", Map.of("script", "Xin chao", "sourceRevisionId", rev.toString()))));
        jobs.enqueueProvider(providerJob("generate_keyframe", Map.of(
                "profile", "vertical_ad_keyframe_v1",
                "payload", Map.of("prompt", "Studio shot", "sourceRevisionId", rev.toString()))));
        jobs.enqueueProvider(providerJob("generate_video", Map.of(
                "profile", "vertical_ad_clip_v2",
                "payload", Map.of("prompt", "Pan", "sourceRevisionId", rev.toString()))));
        jobs.enqueueProvider(providerJob("lipsync_video", Map.of(
                "profile", "vertical_ad_lipsync_v1",
                "payload", Map.of("sourceRevisionId", rev.toString()))));
        jobs.enqueueProvider(providerJob("custom_provider_cap", Map.of("any", "value")));

        verify(events, times(7)).publishEvent(any(ProviderJobRequested.class));

        assertThatThrownBy(() -> jobs.enqueueProvider(providerJob("generate_script", Map.of(
                "profile", "product_ad_v1", "payload", Map.of(), "extra", 1))))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> jobs.enqueueProvider(providerJob("generate_script", Map.of(
                "profile", 123, "payload", Map.of()))))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> jobs.enqueueProvider(providerJob("generate_script", Map.of(
                "profile", "wrong_profile", "payload", Map.of()))))
                .isInstanceOf(ConstraintViolationException.class);
        assertThatThrownBy(() -> jobs.enqueueProvider(providerJob("generate_script", Map.of(
                "profile", "product_ad_v1", "payload", "not-an-object"))))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
        assertThatThrownBy(() -> jobs.enqueueProvider(providerJob("generate_script", Map.of(
                "profile", "product_ad_v1", "payload", Map.of("productName", "")))))
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void providerLimitsUsesVideoBoundsForVideoAndLipsync() {
        MediaLimits video = jobs.providerLimits("generate_video");
        MediaLimits lipsync = jobs.providerLimits("lipsync_video");
        MediaLimits script = jobs.providerLimits("generate_script");

        assertThat(video.maxRuntime()).isEqualTo(Duration.ofMinutes(10));
        assertThat(lipsync.queueTimeout()).isEqualTo(Duration.ofMinutes(15));
        assertThat(script.maxRuntime()).isEqualTo(Duration.ofMinutes(2));
        assertThat(script.queueTimeout()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void putRunInputImageObjectAndReplaceRunInputBindingManagePresetKeys() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        when(personalSpaces.personalSpaceOf(ownerId)).thenReturn(UUID.randomUUID());

        MediaJobInput v1 = jobs.putRunInputImageObject(runId, "preset_1", VALID_JPEG_HEADER);
        assertThat(v1.objectKey()).isEqualTo("runs/" + runId + "/inputs/preset_1");

        MediaJobInput v2 = jobs.putRunInputImageObject(runId, "preset_1", 2, VALID_JPEG_HEADER);
        assertThat(v2.objectKey()).startsWith("runs/" + runId + "/inputs/preset_1-v2-");

        verify(store, times(2)).put(eq(MEDIA_BUCKET), anyString(), eq("image/jpeg"), eq(VALID_JPEG_HEADER),
                eq(S3MediaStore.RUN_INPUT_RETENTION));

        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "preset_1", 1, VALID_JPEG_HEADER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "BAD KEY", VALID_JPEG_HEADER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, null, VALID_JPEG_HEADER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "k", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "k", new byte[] {1, 2}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "k", new byte[] {0x00, (byte) 0xD8, (byte) 0xFF}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "k", new byte[] {(byte) 0xFF, 0x00, (byte) 0xFF}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.putRunInputImageObject(runId, "k", new byte[] {(byte) 0xFF, (byte) 0xD8, 0x00}))
                .isInstanceOf(IllegalArgumentException.class);

        MediaAssetBinding existing = new MediaAssetBinding(runId, "preset_1", UUID.randomUUID(), (short) 0, Instant.now());
        when(bindings.findByRunIdOrderByPositionAsc(runId)).thenReturn(List.of(existing));

        MediaAssetInput replaced = jobs.replaceRunInputBinding(runId, ownerId, v2, 4L);
        assertThat(existing.getAssetId()).isEqualTo(replaced.assetId());
        verify(bindings).save(existing);

        MediaJobInput newInput = new MediaJobInput("preset_2", MEDIA_BUCKET, "runs/" + runId + "/inputs/preset_2");
        MediaAssetInput added = jobs.replaceRunInputBinding(runId, ownerId, newInput, 4L);
        assertThat(added.input()).isEqualTo(newInput);
        verify(bindings, times(2)).save(any(MediaAssetBinding.class));

        assertThatThrownBy(() -> jobs.replaceRunInputBinding(runId, ownerId, null, 4L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.replaceRunInputBinding(runId, ownerId,
                new MediaJobInput(null, MEDIA_BUCKET, "runs/" + runId + "/inputs/a"), 4L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.replaceRunInputBinding(runId, ownerId,
                new MediaJobInput("BAD", MEDIA_BUCKET, "runs/" + runId + "/inputs/a"), 4L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.replaceRunInputBinding(runId, ownerId,
                new MediaJobInput("a", "other-bucket", "runs/" + runId + "/inputs/a"), 4L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.replaceRunInputBinding(runId, ownerId,
                new MediaJobInput("a", MEDIA_BUCKET, null), 4L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.replaceRunInputBinding(runId, ownerId,
                new MediaJobInput("a", MEDIA_BUCKET, "other/key"), 4L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void boundRunInputsAndRunInputsResolveEffectiveKeysAndSkipMissingAssets() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID missingAssetId = UUID.randomUUID();
        when(bindings.findByRunIdOrderByPositionAsc(runId)).thenReturn(List.of(
                new MediaAssetBinding(runId, "k1", a1, (short) 0, Instant.now()),
                new MediaAssetBinding(runId, "k2", a2, (short) 1, Instant.now()),
                new MediaAssetBinding(runId, "k3", missingAssetId, (short) 2, Instant.now())));

        String customKey = "runs/" + runId + "/inputs/k1-v2-abc";
        when(assets.findById(a1)).thenReturn(Optional.of(new MediaAsset(
                a1, ownerId, UUID.randomUUID(), "image", MEDIA_BUCKET, customKey, "image/jpeg", 10L, null, Instant.now())));
        when(assets.findById(a2)).thenReturn(Optional.of(new MediaAsset(
                a2, ownerId, UUID.randomUUID(), "video", "other-bucket", "uploads/k2", "video/mp4", 20L, null, Instant.now())));
        when(assets.findById(missingAssetId)).thenReturn(Optional.empty());

        List<MediaAssetInput> bound = jobs.boundRunInputs(runId);
        assertThat(bound).hasSize(3);
        assertThat(bound.get(0).input().objectKey()).isEqualTo(customKey);
        assertThat(bound.get(1).input().objectKey()).isEqualTo("runs/" + runId + "/inputs/k2");
        assertThat(bound.get(2).input().objectKey()).isEqualTo("runs/" + runId + "/inputs/k3");

        when(store.presignGet(eq(MEDIA_BUCKET), anyString(), anyString(), any()))
                .thenReturn(new S3MediaStore.PresignedGet("https://cdn.local/get", Instant.now().plusSeconds(60)));
        List<RunInput> runInputs = jobs.runInputs(runId);
        assertThat(runInputs).hasSize(2);
        assertThat(runInputs.get(0).bindingKey()).isEqualTo("k1");
        assertThat(runInputs.get(1).bindingKey()).isEqualTo("k2");
    }

    @Test
    void releaseProfileImagesValidatesKeysAndSuppressesMultipleFailures() {
        doThrow(new IllegalStateException("fail-1")).when(store).retag(MEDIA_BUCKET, "profile/a.jpg", "profile-released");
        doThrow(new IllegalStateException("fail-2")).when(store).retag(MEDIA_BUCKET, "profile/b.jpg", "profile-released");

        assertThatThrownBy(() -> jobs.releaseProfileImages(List.of("profile/a.jpg", "profile/b.jpg")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("fail-1")
                .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));

        for (String badKey : List.of("other/a.jpg", "profile/", "profile/a/", "profile/../a")) {
            assertThatThrownBy(() -> jobs.confirmProfileImages(List.of(badKey)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> jobs.confirmProfileImages(java.util.Arrays.asList((String) null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolveImageUploadsRegisterOutputsAndBindRunInputsRejectInvalidInputs() {
        UUID ownerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, null))
                .isInstanceOf(UploadRejectedException.class);
        assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of()))
                .isInstanceOf(UploadRejectedException.class);
        assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of(id, id)))
                .isInstanceOf(UploadRejectedException.class);

        jobs.registerOutputs(ownerId, runId, UUID.randomUUID(), 1, (short) 1, null);
        jobs.registerOutputs(ownerId, runId, UUID.randomUUID(), 1, (short) 1, List.of());

        when(personalSpaces.personalSpaceOf(ownerId)).thenReturn(UUID.randomUUID());
        jobs.registerOutputs(ownerId, runId, UUID.randomUUID(), 1, (short) 1, List.of(
                new MediaOutput("video", MEDIA_BUCKET, "runs/" + runId + "/steps/1/out.mp4", "video/mp4", 100L, Map.of())));
        assertThatThrownBy(() -> jobs.registerOutputs(ownerId, runId, UUID.randomUUID(), 1, (short) 2, List.of(
                new MediaOutput("video", MEDIA_BUCKET, "runs/" + runId + "/steps/1/out.mp4", "video/mp4", 100L, Map.of()))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.registerOutputs(ownerId, runId, UUID.randomUUID(), 1, (short) 1, List.of(
                new MediaOutput("video", "wrong-bucket", "runs/" + runId + "/steps/1/attempts/1/out.mp4", "video/mp4", 100L, Map.of()))))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> jobs.bindRunInputs(runId, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.bindRunInputs(runId, List.of())).isInstanceOf(IllegalArgumentException.class);

        UUID missingId = UUID.randomUUID();
        assertThatThrownBy(() -> jobs.bindRunInputs(runId, List.of(
                new MediaAssetInput(missingId, new MediaJobInput("media", MEDIA_BUCKET, "runs/" + runId + "/inputs/media")))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hardenedImageAndCopyRunInputsCoverMissingAndInvalidContentBranches() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        MediaJobInput source = new MediaJobInput("image_1", UPLOAD_BUCKET, "uploads/img");
        when(assets.findById(assetId)).thenReturn(Optional.of(new MediaAsset(
                assetId, ownerId, UUID.randomUUID(), "image", UPLOAD_BUCKET, "uploads/img", "image/png", 10L, null,
                Instant.now())));

        // Over maxBytes
        when(store.read(eq(UPLOAD_BUCKET), eq("uploads/img"), anyInt())).thenReturn(new byte[10_000_001]);
        assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(new MediaAssetInput(assetId, source))))
                .isInstanceOf(UploadRejectedException.class);

        // Valid PNG signature but unreadable header
        when(store.read(eq(UPLOAD_BUCKET), eq("uploads/img"), anyInt()))
                .thenReturn(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(new MediaAssetInput(assetId, source))))
                .isInstanceOf(UploadRejectedException.class);

        // Non-image upload key 404 rethrows as uploadIds instead of uploadId
        UUID videoId = UUID.randomUUID();
        MediaJobInput nonDefaultKey = new MediaJobInput("video_1", UPLOAD_BUCKET, "uploads/vid");
        when(assets.findById(videoId)).thenReturn(Optional.of(new MediaAsset(
                videoId, ownerId, UUID.randomUUID(), "video", UPLOAD_BUCKET, "uploads/vid", "video/mp4", 10L, null,
                Instant.now())));
        doThrow(new UploadRejectedException("uploadIds", new com.flowcortex.shared.web.LocalizedMessage("upload.again")))
                .when(store).copy(UPLOAD_BUCKET, "uploads/vid", MEDIA_BUCKET, "runs/" + runId + "/inputs/video_1");
        assertThatThrownBy(() -> jobs.copyRunInputs(runId, List.of(new MediaAssetInput(videoId, nonDefaultKey))))
                .isInstanceOfSatisfying(UploadRejectedException.class, e -> assertThat(e.field()).isEqualTo("uploadIds"));
    }

    @Test
    void keepAttachmentsAndResolveUploadCoverRemainingGuardBranches() {
        UUID ownerId = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        UUID uploadId = UUID.randomUUID();
        MediaAssetInput dummy = new MediaAssetInput(uploadId, new MediaJobInput("image_1", UPLOAD_BUCKET, "k"));
        List<MediaAssetInput> eleven = java.util.Collections.nCopies(11, dummy);

        assertThatThrownBy(() -> jobs.keepAttachments(null, List.of(dummy), 1000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.keepAttachments("support/a/", List.of(dummy), 1000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.keepAttachments("support/a", null, 1000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.keepAttachments("support/a", eleven, 1000L))
                .isInstanceOf(IllegalArgumentException.class);

        when(assets.findById(uploadId)).thenReturn(Optional.of(new MediaAsset(
                uploadId, otherOwner, UUID.randomUUID(), "image", UPLOAD_BUCKET, ownerId + "/" + uploadId,
                "image/jpeg", 10L, null, Instant.now())));
        assertThatThrownBy(() -> jobs.resolveUpload(ownerId, uploadId))
                .isInstanceOf(UploadRejectedException.class);

        UUID zeroId = UUID.randomUUID();
        when(assets.findById(zeroId)).thenReturn(Optional.empty());
        when(store.head(UPLOAD_BUCKET, ownerId + "/" + zeroId))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(0L, "video/mp4")));
        assertThatThrownBy(() -> jobs.resolveUpload(ownerId, zeroId))
                .isInstanceOf(UploadRejectedException.class);

        UUID nonImageId = UUID.randomUUID();
        when(assets.findById(nonImageId)).thenReturn(Optional.empty());
        when(store.head(UPLOAD_BUCKET, ownerId + "/" + nonImageId))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(10L, "video/mp4")));
        assertThatThrownBy(() -> jobs.resolveImageUploads(UploadPurpose.RUN_INPUT, ownerId, List.of(nonImageId)))
                .isInstanceOf(UploadRejectedException.class);

        assertThatThrownBy(() -> jobs.bindRunInputs(UUID.randomUUID(), eleven))
                .isInstanceOf(IllegalArgumentException.class);
        // A run of sources has its own, larger bound.
        assertThatThrownBy(() -> jobs.bindRunSources(UUID.randomUUID(),
                java.util.Collections.nCopies(MediaJobs.MAX_RUN_SOURCES + 1, dummy)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("256");
    }

    @Test
    void inspectRunImageAndCopyDistinctImageRunInputsHandleValidDuplicateAndInvalidCases() throws Exception {
        var img1 = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB);
        img1.setRGB(0, 0, 0xFF0000);
        var baos1 = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img1, "png", baos1);
        byte[] png1 = baos1.toByteArray();

        var img2 = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
        img2.setRGB(0, 0, 0x00FF00);
        img2.setRGB(1, 1, 0x0000FF);
        var baos2 = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img2, "png", baos2);
        byte[] png2 = baos2.toByteArray();

        UUID ownerId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        when(store.head(UPLOAD_BUCKET, ownerId + "/" + missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> jobs.inspectRunImage(ownerId, missingId))
                .isInstanceOf(UploadRejectedException.class);

        UUID badTypeId = UUID.randomUUID();
        when(store.head(UPLOAD_BUCKET, ownerId + "/" + badTypeId))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(10L, "text/plain")));
        assertThatThrownBy(() -> jobs.inspectRunImage(ownerId, badTypeId))
                .isInstanceOf(UploadRejectedException.class);

        UUID zeroId = UUID.randomUUID();
        when(store.head(UPLOAD_BUCKET, ownerId + "/" + zeroId))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(0L, "image/png")));
        assertThatThrownBy(() -> jobs.inspectRunImage(ownerId, zeroId))
                .isInstanceOf(UploadRejectedException.class);

        UUID validId = UUID.randomUUID();
        String validKey = ownerId + "/" + validId;
        when(store.head(UPLOAD_BUCKET, validKey))
                .thenReturn(Optional.of(new S3MediaStore.StoredObject(png1.length, "image/png")));
        when(store.read(eq(UPLOAD_BUCKET), eq(validKey), anyInt())).thenReturn(png1);
        var checked = jobs.inspectRunImage(ownerId, validId);
        assertThat(checked.mimeType()).isEqualTo("image/png");
        assertThat(checked.fingerprint()).isNotBlank();

        UUID runId = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID a3 = UUID.randomUUID();
        MediaAsset imgAsset1 = new MediaAsset(a1, ownerId, UUID.randomUUID(), "image", UPLOAD_BUCKET,
                "u/1.png", "image/png", png1.length, null, Instant.now());
        MediaAsset imgAsset2 = new MediaAsset(a2, ownerId, UUID.randomUUID(), "image", UPLOAD_BUCKET,
                "u/2.png", "image/png", png2.length, null, Instant.now());
        MediaAsset vidAsset = new MediaAsset(a3, ownerId, UUID.randomUUID(), "video", UPLOAD_BUCKET,
                "u/3.mp4", "video/mp4", 10L, null, Instant.now());
        when(assets.findById(a1)).thenReturn(Optional.of(imgAsset1));
        when(assets.findById(a2)).thenReturn(Optional.of(imgAsset2));
        when(assets.findById(a3)).thenReturn(Optional.of(vidAsset));
        when(store.read(eq(UPLOAD_BUCKET), eq("u/1.png"), anyInt())).thenReturn(png1);
        when(store.read(eq(UPLOAD_BUCKET), eq("u/2.png"), anyInt())).thenReturn(png2);
        byte[] mp4Prefix = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        when(store.readPrefix(eq(MEDIA_BUCKET), eq("runs/" + runId + "/inputs/img_1"), anyInt()))
                .thenReturn(Optional.of(png1));
        when(store.readPrefix(eq(MEDIA_BUCKET), eq("runs/" + runId + "/inputs/img_2"), anyInt()))
                .thenReturn(Optional.of(png2));
        when(store.readPrefix(eq(MEDIA_BUCKET), eq("runs/" + runId + "/inputs/vid_1"), anyInt()))
                .thenReturn(Optional.of(mp4Prefix));

        List<MediaAssetInput> inputs = List.of(
                new MediaAssetInput(a1, new MediaJobInput("img_1", UPLOAD_BUCKET, "u/1.png")),
                new MediaAssetInput(a2, new MediaJobInput("img_2", UPLOAD_BUCKET, "u/2.png")),
                new MediaAssetInput(a3, new MediaJobInput("vid_1", UPLOAD_BUCKET, "u/3.mp4")));
        List<MediaAssetInput> copied = jobs.copyDistinctImageRunInputs(runId, inputs);
        assertThat(copied).hasSize(3);

        List<MediaAssetInput> dupInputs = List.of(
                new MediaAssetInput(a1, new MediaJobInput("img_1", UPLOAD_BUCKET, "u/1.png")),
                new MediaAssetInput(a2, new MediaJobInput("img_2", UPLOAD_BUCKET, "u/2.png")));
        when(store.read(eq(UPLOAD_BUCKET), eq("u/2.png"), anyInt())).thenReturn(png1);
        assertThatThrownBy(() -> jobs.copyDistinctImageRunInputs(runId, dupInputs))
                .isInstanceOf(UploadRejectedException.class);
    }
}

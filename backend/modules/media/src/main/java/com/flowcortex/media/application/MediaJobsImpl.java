package com.flowcortex.media.application;

import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.KeptImage;
import com.flowcortex.media.api.MediaCapability;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaLimits;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.MediaObjectMissingException;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.RunInput;
import com.flowcortex.media.api.RunInputsBound;
import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.media.api.StoredContentMedia;
import com.flowcortex.media.api.StoredDriveFile;
import com.flowcortex.media.api.provider.ProviderJob;
import com.flowcortex.media.api.provider.ProviderJobPayload;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.media.infrastructure.S3MediaStore;
import com.flowcortex.media.domain.MediaAsset;
import com.flowcortex.media.domain.MediaAssetBinding;
import com.flowcortex.media.infrastructure.MediaAssetBindingRepository;
import com.flowcortex.media.infrastructure.MediaAssetRepository;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.space.api.PersonalSpaces;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
class MediaJobsImpl implements MediaJobs {

    private static final Logger LOG = LoggerFactory.getLogger(MediaJobsImpl.class);
    /** The key of the one input a job built from an upload carries. */
    private static final String UPLOAD_INPUT_KEY = "media";
    private static final Pattern PLAIN_FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,254}");
    /** The attempt directory a step's key carries below its step prefix, absent on keys written before attempts. */
    private static final Pattern ATTEMPT_SEGMENT = Pattern.compile("^attempts/[1-9][0-9]*/(?=.)");
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final Set<String> PROVIDER_PARAMS_KEYS = Set.of("profile", "payload");
    private static final String CONTENT_PREFIX = "content/";
    /** The pictures and music members give their films: below the content prefix for its store rights and tags. */
    private static final String FILM_PICTURE_PREFIX = CONTENT_PREFIX + "film/";
    /** Content copies follow the same lifecycle: pending expires, kept stays. */
    private static final String CONTENT_PENDING = "content-pending";
    private static final String CONTENT_KEPT = "content";
    private static final String DRIVE_PREFIX = "drive/";
    /** Same retention-tag contract as support: pending expires by lifecycle, a kept Drive file does not. */
    private static final String DRIVE_PENDING = "drive-pending";
    private static final String DRIVE_FILE = "drive-file";
    private static final String DRIVE_INPUT_KEY = "file";
    private static final String PROFILE_PREFIX = "profile/";
    /** Profile images: pending expires like a released one, a confirmed one is kept. */
    private static final String PROFILE_IMAGE_TAG = "profile-image";
    private static final String PROFILE_RELEASED = "profile-released";

    /** Retention tag values the media bucket's lifecycle rules key on: pending expires, kept stays. */
    private record RetentionTags(String pending, String kept) {
    }

    /** The key roots attachments may be kept under, each with its own retention tags. */
    private static final Map<String, RetentionTags> ATTACHMENT_ROOTS = Map.of(
            "support/", new RetentionTags("support-pending", "support-attachment"),
            "workflow-review/", new RetentionTags("review-pending", "review-image"));

    private static Optional<RetentionTags> rootTagsOf(String key) {
        return ATTACHMENT_ROOTS.entrySet().stream()
                .filter(root -> key.startsWith(root.getKey()))
                .map(Map.Entry::getValue)
                .findFirst();
    }

    private final ApplicationEventPublisher events;
    private final Validator validator;
    private final MediaProperties properties;
    private final S3MediaStore store;
    private final MediaAssetRepository assets;
    private final MediaAssetBindingRepository bindings;
    private final PersonalSpaces personalSpaces;
    private final UploadPurposePolicy purposes;

    MediaJobsImpl(ApplicationEventPublisher events, Validator validator, MediaProperties properties,
            S3MediaStore store, MediaAssetRepository assets, MediaAssetBindingRepository bindings,
            PersonalSpaces personalSpaces) {
        this.events = events;
        this.validator = validator;
        this.properties = properties;
        this.store = store;
        this.assets = assets;
        this.bindings = bindings;
        this.personalSpaces = personalSpaces;
        this.purposes = new UploadPurposePolicy(properties.upload());
    }

    // MANDATORY: outside a transaction the after-commit externalization never fires and the job
    // would be lost silently. noRollbackFor: an invalid job must not doom the caller's
    // transaction, so the caller can still record the failure in it.
    @Override
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = ConstraintViolationException.class)
    public void enqueue(MediaJob job) {
        Set<ConstraintViolation<MediaJob>> violations = validator.validate(job);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        events.publishEvent(new MediaJobRequested(job));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = ConstraintViolationException.class)
    public void enqueueProvider(ProviderJob job) {
        Set<ConstraintViolation<ProviderJob>> violations = validator.validate(job);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        validateProviderParams(job);
        events.publishEvent(new ProviderJobRequested(job));
    }

    /** {@code params} is a map no annotation can bound, so it is checked against the
     * {@code productAdParams}/{@code speechParams} definitions the provider job schema names. */
    private void validateProviderParams(ProviderJob job) {
        ProviderParams contract = switch (job.capability()) {
            case "generate_script" -> new ProviderParams(Set.of("product_ad_v1"), ProviderJobPayload.ProductAd.class);
            case "generate_storyboard" -> new ProviderParams(Set.of("product_ad_storyboard_v1"),
                    ProviderJobPayload.Storyboard.class);
            case "generate_speech" -> new ProviderParams(Set.of("vi_voice_v1"), ProviderJobPayload.Speech.class);
            case "generate_keyframe" -> new ProviderParams(Set.of("vertical_ad_keyframe_v1"),
                    ProviderJobPayload.Keyframe.class);
            case "generate_video" -> new ProviderParams(Set.of("vertical_ad_clip_v1", "vertical_ad_clip_v2"),
                    ProviderJobPayload.Video.class);
            case "lipsync_video" -> new ProviderParams(Set.of("vertical_ad_lipsync_v1"),
                    ProviderJobPayload.Lipsync.class);
            default -> null;
        };
        if (contract == null) {
            return;
        }
        Set<String> unknown = new TreeSet<>(job.params().keySet());
        unknown.removeAll(PROVIDER_PARAMS_KEYS);
        if (!unknown.isEmpty()) {
            throw new ConstraintViolationException("params has keys the " + job.capability()
                    + " contract does not define: " + unknown, Set.of());
        }
        Object rawProfile = job.params().get("profile");
        if (!(rawProfile instanceof String profileValue) || !contract.profiles().contains(profileValue)) {
            throw new ConstraintViolationException("params.profile must be one of " + contract.profiles() + " for "
                    + job.capability(), Set.of());
        }
        Object payload;
        try {
            payload = MAPPER.convertValue(job.params().get("payload"), contract.payload());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("params.payload does not match the "
                    + job.capability() + " contract", e);
        }
        Set<? extends ConstraintViolation<?>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
    }

    private record ProviderParams(Set<String> profiles, Class<?> payload) {
    }

    @Override
    public boolean isEnabled() {
        return properties.enabled();
    }

    @Override
    public MediaLimits limitsFor(String capability) {
        MediaCapability known = MediaCapability.fromValue(capability);
        return new MediaLimits(properties.queueTimeout(), properties.maxRuntime().get(known.value()),
                largestMediaInputBytes());
    }

    @Override
    public MediaLimits providerLimits(String capability) {
        if ("generate_video".equals(capability) || "lipsync_video".equals(capability)) {
            return new MediaLimits(properties.providerVideoQueueTimeout(), properties.providerVideoMaxRuntime(),
                    largestMediaInputBytes());
        }
        return new MediaLimits(properties.providerQueueTimeout(), properties.providerMaxRuntime(),
                largestMediaInputBytes());
    }

    /** A capability's input is an audio or video upload, so its bound is the larger of those two caps. */
    private long largestMediaInputBytes() {
        return Math.max(properties.upload().maxVideoBytes(), properties.upload().maxAudioBytes());
    }

    @Override
    public UploadGrant prepareUpload(UploadPurpose purpose, UUID ownerId, String fileName, long size) {
        UploadPurposePolicy.Allowed allowed = purposes.grant(purpose, fileName, size);
        UUID uploadId = UUID.randomUUID();
        String bucket = properties.s3().uploadBucket();
        String key = purposes.objectKey(purpose, ownerId, uploadId);
        S3MediaStore.PresignedPut put = store.presignPut(bucket, key, allowed.contentType(), size,
                properties.upload().urlTtl());
        LOG.info("Upload grant issued: purpose={} bucket={} key={} size={} expiresAt={}", purpose, bucket, key, size,
                put.expiresAt());
        return new UploadGrant(uploadId, put.url(), "PUT", put.headers(), put.expiresAt(), allowed.maxBytes());
    }

    @Override
    @Transactional
    public MediaAssetInput resolveUpload(UUID ownerId, UUID uploadId) {
        return resolveAndRegister(UploadPurpose.RUN_INPUT, ownerId, uploadId, UPLOAD_INPUT_KEY,
                properties.upload().mediaExtensions(), null);
    }

    @Override
    @Transactional
    public MediaAssetInput resolveDocumentUpload(UUID ownerId, UUID uploadId) {
        return resolveAndRegister(UploadPurpose.RUN_INPUT, ownerId, uploadId, UPLOAD_INPUT_KEY,
                List.copyOf(MediaProperties.Upload.DOCUMENT_MIME_TYPES.keySet()), null);
    }

    @Override
    @Transactional
    public List<MediaAssetInput> resolveImageUploads(UploadPurpose purpose, UUID ownerId, List<UUID> uploadIds) {
        if (uploadIds == null || uploadIds.isEmpty() || uploadIds.size() > 10
                || uploadIds.stream().distinct().count() != uploadIds.size()) {
            throw new UploadRejectedException("uploadIds", new LocalizedMessage("upload.imageCount"));
        }
        List<MediaAssetInput> resolved = new java.util.ArrayList<>();
        List<String> anyAllowed = List.copyOf(purposes.mimeTypes(purpose).keySet());
        for (int index = 0; index < uploadIds.size(); index++) {
            resolved.add(resolveAndRegister(purpose, ownerId, uploadIds.get(index), "image_" + (index + 1),
                    anyAllowed, "image/"));
        }
        return List.copyOf(resolved);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public List<MediaAssetInput> copyRunInputs(UUID runId, List<MediaAssetInput> inputs) {
        return copyRunInputs(runId, inputs, null, MAX_BOUND_INPUTS);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public List<MediaAssetInput> copyDistinctImageRunInputs(UUID runId, List<MediaAssetInput> inputs) {
        return copyRunInputs(runId, inputs, new HashSet<>(), MAX_BOUND_INPUTS);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public List<MediaAssetInput> copyRunSources(UUID runId, List<MediaAssetInput> inputs) {
        return copyRunInputs(runId, inputs, null, MAX_RUN_SOURCES);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MediaAssetInput> outputAsset(UUID ownerId, String bucket, String objectKey) {
        return assets.findByOwnerIdAndBucketAndObjectKey(ownerId, bucket, objectKey)
                .map(asset -> new MediaAssetInput(asset.getId(),
                        new MediaJobInput(UPLOAD_INPUT_KEY, bucket, objectKey)));
    }

    @Override
    public CheckedUploadImage inspectRunImage(UUID ownerId, UUID uploadId) {
        return inspectImage(properties.s3().uploadBucket(),
                purposes.objectKey(UploadPurpose.RUN_INPUT, ownerId, uploadId));
    }

    @Override
    public CheckedUploadImage inspectStoredImage(String bucket, String objectKey) {
        if (!properties.s3().bucket().equals(bucket)) {
            throw refused(bucket, objectKey, "not the media bucket", new LocalizedMessage("upload.again"));
        }
        return inspectImage(bucket, objectKey);
    }

    private CheckedUploadImage inspectImage(String bucket, String key) {
        S3MediaStore.StoredObject stored = store.head(bucket, key)
                .orElseThrow(() -> refused(bucket, key, "no object", new LocalizedMessage("upload.again")));
        String contentType = realTypeOf(bucket, key, stored);
        long maxBytes = purposes.maxBytes(UploadPurpose.RUN_INPUT, "image");
        if (contentType == null || !Set.of("image/jpeg", "image/png", "image/webp").contains(contentType)
                || stored.size() < 1 || stored.size() > maxBytes) {
            throw new UploadRejectedException("uploadIds", invalidContentDetail("image"));
        }
        HardenedImage image = hardenedImage(new MediaJobInput("image", bucket, key), contentType,
                maxBytes, "uploadIds", reason -> new UploadRejectedException("uploadIds", invalidContentDetail("image")));
        return new CheckedUploadImage(image.contentType(), image.bytes(), image.fingerprint());
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public void putFilmPicture(UUID pictureId, CheckedUploadImage image) {
        store.put(properties.s3().bucket(), filmPictureKey(pictureId), image.mimeType(), image.bytes(),
                CONTENT_PENDING);
    }

    @Override
    public boolean keepFilmPicture(UUID ownerId, UUID pictureId) {
        String bucket = properties.s3().bucket();
        String key = filmPictureKey(pictureId);
        S3MediaStore.StoredObject stored = store.head(bucket, key).orElse(null);
        if (stored == null) {
            return false;
        }
        assets.insertIfAbsent(pictureId, ownerId, personalSpaces.personalSpaceOf(ownerId),
                MediaProperties.Upload.kindOf(stored.contentType()), bucket, key, stored.contentType(), stored.size(),
                stored.checksum(), Instant.now());
        store.retag(bucket, key, CONTENT_KEPT);
        return true;
    }

    @Override
    public void releaseFilmPicture(UUID pictureId) {
        String bucket = properties.s3().bucket();
        String key = filmPictureKey(pictureId);
        if (store.head(bucket, key).isPresent()) {
            store.retag(bucket, key, CONTENT_PENDING);
        }
    }

    @Override
    public CheckedUploadImage readFilmPicture(UUID pictureId) {
        return inspectImage(properties.s3().bucket(), filmPictureKey(pictureId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MediaAssetInput> filmPicture(UUID ownerId, UUID pictureId) {
        return outputAsset(ownerId, properties.s3().bucket(), filmPictureKey(pictureId));
    }

    @Override
    public void inspectRunSound(UUID ownerId, UUID uploadId) {
        String bucket = properties.s3().uploadBucket();
        String key = purposes.objectKey(UploadPurpose.RUN_INPUT, ownerId, uploadId);
        S3MediaStore.StoredObject stored = store.head(bucket, key)
                .orElseThrow(() -> new UploadRejectedException("uploadId", new LocalizedMessage("upload.again")));
        String contentType = stored.contentType();
        if (!"audio".equals(MediaProperties.Upload.kindOf(contentType))
                || !purposes.mimeTypes(UploadPurpose.RUN_INPUT).containsValue(contentType)) {
            throw new UploadRejectedException("uploadId", invalidContentDetail("audio"));
        }
        if (stored.size() < 1 || stored.size() > purposes.maxBytes(UploadPurpose.RUN_INPUT, "audio")) {
            throw new UploadRejectedException("uploadId", purposes.sizeDetail(UploadPurpose.RUN_INPUT, "audio"));
        }
        requireSound(bucket, key);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public void copyFilmMusic(UUID ownerId, UUID uploadId, UUID musicId) {
        String bucket = properties.s3().bucket();
        String key = filmPictureKey(musicId);
        store.copy(properties.s3().uploadBucket(), purposes.objectKey(UploadPurpose.RUN_INPUT, ownerId, uploadId),
                bucket, key, CONTENT_PENDING);
        requireSound(bucket, key);
    }

    @Override
    public boolean hasFilmMusic(UUID ownerId, UUID musicId) {
        if (filmPicture(ownerId, musicId).isEmpty()) {
            return false;
        }
        try {
            return isSound(properties.s3().bucket(), filmPictureKey(musicId));
        } catch (S3Exception e) {
            if (e.statusCode() != 403) {
                throw e;
            }
            LOG.error("Object store denied reading the music of a film, so the backend's store policy may be "
                    + "missing a grant", e);
            return false;
        }
    }

    private void requireSound(String bucket, String key) {
        if (!isSound(bucket, key)) {
            throw new UploadRejectedException("uploadId", invalidContentDetail("audio"));
        }
    }

    /** By its first bytes; false also for a file that is gone. */
    private boolean isSound(String bucket, String key) {
        return store.readPrefix(bucket, key, ContentSniffer.PREFIX_LENGTH)
                .filter(prefix -> ContentSniffer.matches("audio", prefix)).isPresent();
    }

    private static String filmPictureKey(UUID pictureId) {
        return FILM_PICTURE_PREFIX + pictureId;
    }

    private List<MediaAssetInput> copyRunInputs(UUID runId, List<MediaAssetInput> inputs, Set<String> fingerprints,
            int limit) {
        requireBindable(inputs, limit);
        String bucket = properties.s3().bucket();
        if (fingerprints == null) {
            List<MediaAssetInput> copies = new java.util.ArrayList<>(inputs.size());
            for (MediaAssetInput input : inputs) {
                MediaJobInput source = input.input();
                String targetKey = runInputKey(runId, source.key());
                MediaAsset asset = assets.findById(input.assetId())
                        .orElseThrow(() -> new IllegalStateException("Bound asset is not registered: " + input.assetId()));
                if ("image".equals(asset.getKind())) {
                    HardenedImage image = hardenedImage(source, asset.getMimeType(),
                            purposes.maxBytes(UploadPurpose.RUN_INPUT, "image"), "uploadIds", reason -> {
                                LOG.info("Upload refused at run start: bucket={} key={} reason={}", source.bucket(),
                                        source.objectKey(), reason);
                                return new UploadRejectedException("uploadIds", invalidContentDetail("image"));
                            });
                    store.put(bucket, targetKey, image.contentType(), image.bytes(), S3MediaStore.RUN_INPUT_RETENTION);
                } else {
                    copyNonImageInput(source, bucket, targetKey);
                }
                if (properties.upload().contentCheck().enabled()) {
                    checkContent(input.assetId(), bucket, targetKey);
                }
                copies.add(new MediaAssetInput(input.assetId(),
                        new MediaJobInput(source.key(), bucket, targetKey)));
            }
            return List.copyOf(copies);
        }

        record PreparedInput(MediaAssetInput input, String targetKey, HardenedImage image) { }

        List<PreparedInput> prepared = new java.util.ArrayList<>(inputs.size());
        for (MediaAssetInput input : inputs) {
            MediaJobInput source = input.input();
            String targetKey = runInputKey(runId, source.key());
            MediaAsset asset = assets.findById(input.assetId())
                    .orElseThrow(() -> new IllegalStateException("Bound asset is not registered: " + input.assetId()));
            HardenedImage image = null;
            if ("image".equals(asset.getKind())) {
                image = hardenedImage(source, asset.getMimeType(),
                        purposes.maxBytes(UploadPurpose.RUN_INPUT, "image"), "uploadIds", reason -> {
                            LOG.info("Upload refused at run start: bucket={} key={} reason={}", source.bucket(),
                                    source.objectKey(), reason);
                            return new UploadRejectedException("uploadIds", invalidContentDetail("image"));
                        });
                if (!fingerprints.add(image.fingerprint())) {
                    throw new UploadRejectedException("uploadIds", new LocalizedMessage("workflow.adVideo.duplicateImage"));
                }
            }
            prepared.add(new PreparedInput(input, targetKey, image));
        }
        List<MediaAssetInput> copies = new java.util.ArrayList<>(prepared.size());
        for (PreparedInput entry : prepared) {
            MediaAssetInput input = entry.input();
            MediaJobInput source = input.input();
            String targetKey = entry.targetKey();
            if (entry.image() != null) {
                store.put(bucket, targetKey, entry.image().contentType(), entry.image().bytes(),
                        S3MediaStore.RUN_INPUT_RETENTION);
            } else {
                copyNonImageInput(source, bucket, targetKey);
            }
            if (properties.upload().contentCheck().enabled()) {
                checkContent(input.assetId(), bucket, targetKey);
            }
            copies.add(new MediaAssetInput(input.assetId(),
                    new MediaJobInput(source.key(), bucket, targetKey)));
        }
        return List.copyOf(copies);
    }

    private void copyNonImageInput(MediaJobInput source, String bucket, String targetKey) {
        try {
            store.copy(source.bucket(), source.objectKey(), bucket, targetKey);
        } catch (UploadRejectedException e) {
            if (UPLOAD_INPUT_KEY.equals(source.key())) {
                throw new UploadRejectedException("uploadId", e.detail());
            }
            throw e;
        }
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public MediaJobInput putRunInputImageObject(UUID runId, String bindingKey, byte[] jpegBytes) {
        validatePresetJpeg(bindingKey, jpegBytes);
        String bucket = properties.s3().bucket();
        String targetKey = runInputKey(runId, bindingKey);
        store.put(bucket, targetKey, "image/jpeg", jpegBytes, S3MediaStore.RUN_INPUT_RETENTION);
        return new MediaJobInput(bindingKey, bucket, targetKey);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public MediaJobInput putRunInputImageObject(UUID runId, String bindingKey, int attempt, byte[] jpegBytes) {
        if (attempt < 2) {
            throw new IllegalArgumentException("Regeneration attempt must be >= 2");
        }
        validatePresetJpeg(bindingKey, jpegBytes);
        String bucket = properties.s3().bucket();
        String targetKey = runInputKey(runId, bindingKey + "-v" + attempt + "-" + UUID.randomUUID());
        store.put(bucket, targetKey, "image/jpeg", jpegBytes, S3MediaStore.RUN_INPUT_RETENTION);
        return new MediaJobInput(bindingKey, bucket, targetKey);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MediaAssetInput replaceRunInputBinding(UUID runId, UUID ownerId, MediaJobInput storedObject, long bytes) {
        String bucket = properties.s3().bucket();
        String runInputPrefix = "runs/" + runId + "/inputs/";
        if (storedObject == null || storedObject.key() == null || !storedObject.key().matches("[a-z0-9_-]{1,32}")
                || !bucket.equals(storedObject.bucket())
                || storedObject.objectKey() == null
                || !MediaJob.isBelow(runInputPrefix, storedObject.objectKey())) {
            throw new IllegalArgumentException("Replacement input must be a valid object below " + runInputPrefix);
        }
        Instant now = Instant.now();
        UUID assetId = UUID.randomUUID();
        assets.save(new MediaAsset(assetId, ownerId, personalSpaces.personalSpaceOf(ownerId), "image",
                bucket, storedObject.objectKey(), "image/jpeg", bytes, null, now));
        List<MediaAssetBinding> existing = bindings.findByRunIdOrderByPositionAsc(runId);
        Optional<MediaAssetBinding> current = existing.stream()
                .filter(b -> storedObject.key().equals(b.getBindingKey()))
                .findFirst();
        if (current.isPresent()) {
            current.get().replaceAsset(assetId);
            bindings.save(current.get());
        } else {
            short nextPos = (short) (existing.stream().mapToInt(MediaAssetBinding::getPosition).max().orElse(-1) + 1);
            bindings.save(new MediaAssetBinding(runId, storedObject.key(), assetId, nextPos, now));
        }
        return new MediaAssetInput(assetId, storedObject);
    }

    @Override
    public boolean hasStockSound(String key) {
        requireStockSound(key);
        String bucket = properties.s3().bucket();
        try {
            return store.head(bucket, key).isPresent();
        } catch (S3Exception e) {
            if (e.statusCode() != 403) {
                throw e;
            }
            // A missing file reads like this to a client that may not list the bucket; either way it cannot be had.
            LOG.error("Object store denied reading a sound of the product, so the backend's store policy may be "
                    + "missing a grant: bucket={} key={}", bucket, key, e);
            return false;
        }
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public StockSound copyStockSound(UUID runId, String bindingKey, String key) {
        requireStockSound(key);
        String bucket = properties.s3().bucket();
        String targetKey = runInputKey(runId, bindingKey);
        long bytes = store.head(bucket, key)
                .orElseThrow(() -> new IllegalStateException("The object store has no sound at " + key))
                .size();
        store.copy(bucket, key, bucket, targetKey);
        return new StockSound(new MediaJobInput(bindingKey, bucket, targetKey), bytes);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MediaAssetInput registerStockSound(UUID ownerId, StockSound sound) {
        UUID assetId = UUID.randomUUID();
        assets.save(new MediaAsset(assetId, ownerId, personalSpaces.personalSpaceOf(ownerId), "audio",
                sound.input().bucket(), sound.input().objectKey(), "audio/mpeg", sound.bytes(), null,
                Instant.now()));
        return new MediaAssetInput(assetId, sound.input());
    }

    private static void requireStockSound(String key) {
        if (key == null || !MediaJob.isBelow(STOCK_SOUND_PREFIX, key)) {
            throw new IllegalArgumentException("Not a sound of the product: " + key);
        }
    }

    private static void validatePresetJpeg(String bindingKey, byte[] jpegBytes) {
        if (bindingKey == null || !bindingKey.matches("[a-z0-9_-]{1,32}") || jpegBytes == null || jpegBytes.length < 3
                || (jpegBytes[0] & 0xFF) != 0xFF || (jpegBytes[1] & 0xFF) != 0xD8 || (jpegBytes[2] & 0xFF) != 0xFF) {
            throw new IllegalArgumentException("Preset image must be a valid JPEG with a safe binding key");
        }
    }

    static String effectiveRunInputKey(String mediaBucket, UUID runId, String bindingKey, MediaAsset asset) {
        String runInputPrefix = "runs/" + runId + "/inputs/";
        if (asset != null && mediaBucket.equals(asset.getBucket())
                && asset.getObjectKey() != null && MediaJob.isBelow(runInputPrefix, asset.getObjectKey())) {
            return asset.getObjectKey();
        }
        return runInputKey(runId, bindingKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MediaAssetInput> boundRunInputs(UUID runId) {
        String bucket = properties.s3().bucket();
        return bindings.findByRunIdOrderByPositionAsc(runId).stream()
                .map(binding -> {
                    MediaAsset asset = assets.findById(binding.getAssetId()).orElse(null);
                    String objectKey = effectiveRunInputKey(bucket, runId, binding.getBindingKey(), asset);
                    return new MediaAssetInput(binding.getAssetId(), new MediaJobInput(
                            binding.getBindingKey(), bucket, objectKey));
                })
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public List<MediaOutput> copyStepOutputs(UUID fromRunId, UUID toRunId, int stepOrder,
            List<MediaOutput> outputs) {
        String sourcePrefix = MediaJob.outputPrefix(fromRunId, stepOrder);
        String targetPrefix = MediaJob.outputPrefix(toRunId, stepOrder, 1);
        List<String> targetKeys = new java.util.ArrayList<>();
        for (MediaOutput output : outputs) {
            if (!MediaJob.isBelow(sourcePrefix, output.objectKey())) {
                throw new IllegalArgumentException("Output is not below the source step: " + output.objectKey());
            }
            targetKeys.add(targetPrefix + ATTEMPT_SEGMENT.matcher(output.objectKey()
                    .substring(sourcePrefix.length())).replaceFirst(""));
        }
        List<MediaOutput> copies = new java.util.ArrayList<>();
        for (int index = 0; index < outputs.size(); index++) {
            MediaOutput output = outputs.get(index);
            store.copyWithoutTags(output.bucket(), output.objectKey(), output.bucket(), targetKeys.get(index));
            copies.add(new MediaOutput(output.name(), output.bucket(), targetKeys.get(index), output.mime(),
                    output.bytes(), output.meta()));
        }
        return List.copyOf(copies);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean runInputsStored(UUID runId) {
        String bucket = properties.s3().bucket();
        return bindings.findByRunIdOrderByPositionAsc(runId).stream()
                .allMatch(binding -> {
                    MediaAsset asset = assets.findById(binding.getAssetId()).orElse(null);
                    return store.head(bucket, effectiveRunInputKey(bucket, runId, binding.getBindingKey(), asset))
                            .isPresent();
                });
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public List<StoredAttachment> keepAttachments(String keyPrefix, List<MediaAssetInput> inputs, long maxBytes) {
        RetentionTags tags = keyPrefix == null || keyPrefix.endsWith("/") ? null : rootTagsOf(keyPrefix).orElse(null);
        if (tags == null) {
            throw new IllegalArgumentException("Attachments are kept only under " + ATTACHMENT_ROOTS.keySet() + ": "
                    + keyPrefix);
        }
        if (inputs == null || inputs.isEmpty() || inputs.size() > 10) {
            throw new IllegalArgumentException("Keep between 1 and 10 attachments");
        }
        List<MediaAsset> sources = new java.util.ArrayList<>();
        for (MediaAssetInput input : inputs) {
            MediaAsset asset = assets.findById(input.assetId())
                    .orElseThrow(() -> new IllegalStateException("Attachment is not registered: " + input.assetId()));
            if (!"image".equals(asset.getKind()) || asset.getBytes() > maxBytes) {
                LOG.info("Attachment refused: asset={} kind={} bytes={} max={}", asset.getId(), asset.getKind(),
                        asset.getBytes(), maxBytes);
                throw new UploadRejectedException("uploadIds",
                        new LocalizedMessage("upload.attachmentSize", maxBytes));
            }
            sources.add(asset);
        }
        String bucket = properties.s3().bucket();
        List<StoredAttachment> kept = new java.util.ArrayList<>();
        for (int index = 0; index < inputs.size(); index++) {
            MediaJobInput source = inputs.get(index).input();
            String targetKey = keyPrefix + "/" + (index + 1);
            HardenedImage image = hardenedImage(source, sources.get(index).getMimeType(), maxBytes,
                    "uploadIds", reason -> refusedAttachment(source.bucket(), source.objectKey(), reason));
            store.put(bucket, targetKey, image.contentType(), image.bytes(), tags.pending());
            if (properties.upload().contentCheck().enabled()) {
                byte[] prefix = store.readPrefix(bucket, targetKey, ContentSniffer.PREFIX_LENGTH)
                        .orElseThrow(() -> refusedAttachment(bucket, targetKey, "gone before the content check"));
                if (!ContentSniffer.matches("image", prefix)) {
                    throw refusedAttachment(bucket, targetKey, "content is not image");
                }
                if (!sniffedImageType(prefix).equals(sources.get(index).getMimeType())) {
                    throw refusedAttachment(bucket, targetKey, "content is not " + sources.get(index).getMimeType());
                }
            }
            MediaAsset asset = sources.get(index);
            kept.add(new StoredAttachment(bucket, targetKey, asset.getMimeType(), image.bytes().length));
        }
        List<StoredAttachment> retagged = new java.util.ArrayList<>();
        try {
            for (StoredAttachment attachment : kept) {
                store.retag(bucket, attachment.objectKey(), tags.kept());
                retagged.add(attachment);
            }
        } catch (RuntimeException e) {
            try {
                releaseAttachments(retagged);
            } catch (RuntimeException release) {
                e.addSuppressed(release);
            }
            throw e;
        }
        return List.copyOf(kept);
    }

    @Override
    public void releaseAttachments(List<StoredAttachment> attachments) {
        String bucket = properties.s3().bucket();
        for (StoredAttachment attachment : attachments) {
            if (!bucket.equals(attachment.bucket()) || rootTagsOf(attachment.objectKey()).isEmpty()) {
                throw new IllegalArgumentException("Not a kept attachment: " + attachment.bucket() + "/"
                        + attachment.objectKey());
            }
        }
        RuntimeException first = null;
        for (StoredAttachment attachment : attachments) {
            try {
                store.retag(bucket, attachment.objectKey(), rootTagsOf(attachment.objectKey()).orElseThrow().pending());
                LOG.info("Attachment released: bucket={} key={}", bucket, attachment.objectKey());
            } catch (RuntimeException e) {
                LOG.warn("Attachment release failed: bucket={} key={} error={}", bucket, attachment.objectKey(),
                        e.getClass().getSimpleName());
                if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public StoredContentMedia keepContentMedia(UUID ownerId, UUID uploadId, UUID mediaId) {
        try {
            return keepContent(ownerId, uploadId, mediaId);
        } catch (UploadRejectedException e) {
            // The store and the image checks name the batch field of run starts; this port has one upload.
            if ("uploadId".equals(e.field())) {
                throw e;
            }
            throw new UploadRejectedException("uploadId", e.detail());
        }
    }

    private StoredContentMedia keepContent(UUID ownerId, UUID uploadId, UUID mediaId) {
        MediaAsset asset = registerUpload(UploadPurpose.CONTENT_MEDIA, ownerId, uploadId,
                List.copyOf(purposes.mimeTypes(UploadPurpose.CONTENT_MEDIA).keySet()), null);
        MediaJobInput source = new MediaJobInput(UPLOAD_INPUT_KEY, properties.s3().uploadBucket(),
                purposes.objectKey(UploadPurpose.CONTENT_MEDIA, ownerId, uploadId));
        String bucket = properties.s3().bucket();
        String key = CONTENT_PREFIX + mediaId;
        String kind = asset.getKind();
        String contentType = asset.getMimeType();
        long size = asset.getBytes();
        if ("image".equals(kind)) {
            HardenedImage image = hardenedImage(source, contentType,
                    purposes.maxBytes(UploadPurpose.CONTENT_MEDIA, kind), "uploadId",
                    reason -> refusedContent(bucket, key, reason, kind));
            store.put(bucket, key, image.contentType(), image.bytes(), CONTENT_PENDING);
            contentType = image.contentType();
            size = image.bytes().length;
        } else {
            store.copy(source.bucket(), source.objectKey(), bucket, key, CONTENT_PENDING);
        }
        if (properties.upload().contentCheck().enabled()) {
            byte[] prefix = store.readPrefix(bucket, key, ContentSniffer.PREFIX_LENGTH)
                    .orElseThrow(() -> refusedContent(bucket, key, "gone before the content check", kind));
            if (!ContentSniffer.matches(kind, prefix)) {
                throw refusedContent(bucket, key, "content is not " + kind, kind);
            }
            if ("image".equals(kind) && !sniffedImageType(prefix).equals(contentType)) {
                throw refusedContent(bucket, key, "content is not " + contentType, kind);
            }
        }
        store.retag(bucket, key, CONTENT_KEPT);
        LOG.info("Content media kept: bucket={} key={} kind={} bytes={}", bucket, key, kind, size);
        return new StoredContentMedia(bucket, key, contentType, kind, size);
    }

    @Override
    public void releaseContentMedia(StoredContentMedia media) {
        String bucket = properties.s3().bucket();
        if (!bucket.equals(media.bucket()) || !media.objectKey().startsWith(CONTENT_PREFIX)
                || media.objectKey().length() == CONTENT_PREFIX.length()) {
            throw new IllegalArgumentException("Not a kept content copy: " + media.bucket() + "/"
                    + media.objectKey());
        }
        store.retag(bucket, media.objectKey(), CONTENT_PENDING);
        LOG.info("Content media released: bucket={} key={}", bucket, media.objectKey());
    }

    /** The refused copy keeps its pending tag and expires; the backend may not delete in the media bucket. */
    private UploadRejectedException refusedContent(String bucket, String key, String reason, String kind) {
        LOG.info("Content media refused: bucket={} key={} reason={}", bucket, key, reason);
        return new UploadRejectedException("uploadId", invalidContentDetail(UploadPurpose.CONTENT_MEDIA, kind));
    }

    /**
     * Copies a registered upload to {@code targetKey} of the media bucket, tagged pending: an image is read,
     * checked and written without its metadata, anything else is copied server-side.
     *
     * @return the size of the stored bytes
     */
    private long copyPending(UploadPurpose purpose, MediaAsset asset, String targetKey) {
        String bucket = properties.s3().bucket();
        MediaJobInput source = new MediaJobInput(DRIVE_INPUT_KEY, asset.getBucket(), asset.getObjectKey());
        if ("image".equals(asset.getKind())) {
            HardenedImage image = hardenedImage(source, asset.getMimeType(), purposes.maxBytes(purpose, "image"),
                    "uploadId", reason -> {
                        LOG.info("Drive file refused: bucket={} key={} reason={}", source.bucket(),
                                source.objectKey(), reason);
                        return new UploadRejectedException("uploadId", invalidContentDetail(purpose, "image"));
                    });
            store.put(bucket, targetKey, image.contentType(), image.bytes(), DRIVE_PENDING);
            return image.bytes().length;
        }
        try {
            store.copy(source.bucket(), source.objectKey(), bucket, targetKey, DRIVE_PENDING);
        } catch (UploadRejectedException e) {
            throw new UploadRejectedException("uploadId", e.detail());
        }
        return asset.getBytes();
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public StoredDriveFile keepLibraryFile(UUID ownerId, UUID uploadId, UUID spaceId, UUID assetId) {
        if (!properties.enabled()) {
            throw new MediaStoreUnavailableException("Media is switched off; no library file is kept", null);
        }
        try {
            return keepRegisteredLibraryFile(ownerId, uploadId, spaceId, assetId);
        } catch (UploadRejectedException e) {
            // The store and the image checks name the batch field of run starts; this port has one upload.
            throw "uploadId".equals(e.field()) ? e : new UploadRejectedException("uploadId", e.detail());
        } catch (SdkException e) {
            LOG.warn("Library file not kept: upload={} space={} asset={}", uploadId, spaceId, assetId, e);
            throw new MediaStoreUnavailableException("Library file not kept: the object store did not answer", e);
        }
    }

    private StoredDriveFile keepRegisteredLibraryFile(UUID ownerId, UUID uploadId, UUID spaceId, UUID assetId) {
        Map<String, String> types = purposes.mimeTypes(UploadPurpose.LIBRARY_ASSET);
        MediaAsset asset = registerUpload(UploadPurpose.LIBRARY_ASSET, ownerId, uploadId,
                List.copyOf(types.keySet()), null);
        String extension = types.entrySet().stream()
                .filter(type -> type.getValue().equals(asset.getMimeType()))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow();
        String bucket = properties.s3().bucket();
        String targetKey = DRIVE_PREFIX + spaceId + "/" + assetId;
        long bytes = copyPending(UploadPurpose.LIBRARY_ASSET, asset, targetKey);
        checkLibraryContent(asset.getKind(), extension, bucket, targetKey);
        return new StoredDriveFile(bucket, targetKey, assetId + "." + extension, asset.getMimeType(), bytes,
                asset.getKind());
    }

    /** Always on, whatever the content-check switch says: the copy is out of the member's reach, the upload is not. */
    private void checkLibraryContent(String kind, String extension, String bucket, String key) {
        if (!MediaProperties.Upload.DOCUMENT.equals(kind)) {
            byte[] prefix = libraryPrefix(bucket, key);
            if (!ContentSniffer.matches(kind, prefix)) {
                throw refused(bucket, key, "content is not " + kind,
                        invalidContentDetail(UploadPurpose.LIBRARY_ASSET, kind));
            }
            return;
        }
        int cap = Math.toIntExact(MediaProperties.Upload.DOCUMENT_MAX_BYTES);
        byte[] content = "pdf".equals(extension) ? libraryPrefix(bucket, key) : store.read(bucket, key, cap);
        if (content.length > cap) {
            throw refused(bucket, key, "over " + cap + " bytes",
                    purposes.sizeDetail(UploadPurpose.LIBRARY_ASSET, kind));
        }
        DocumentInspection.Verdict verdict = DocumentInspection.inspect(extension, content);
        if (verdict != DocumentInspection.Verdict.OK) {
            String type = extension.toUpperCase(Locale.ROOT);
            throw refused(bucket, key, "not a " + extension + " (" + verdict + ")",
                    verdict == DocumentInspection.Verdict.PROTECTED_OR_OLD
                            ? new LocalizedMessage("upload.documentProtected", type)
                            : new LocalizedMessage("upload.documentMismatch", type));
        }
    }

    private byte[] libraryPrefix(String bucket, String key) {
        return store.readPrefix(bucket, key, ContentSniffer.PREFIX_LENGTH)
                .orElseThrow(() -> refused(bucket, key, "gone before the content check",
                        new LocalizedMessage("upload.again")));
    }

    @Override
    public void confirmDriveFile(StoredDriveFile file) {
        requireDriveFile(file);
        store.retag(file.bucket(), file.objectKey(), DRIVE_FILE);
    }

    @Override
    public void releaseDriveFile(StoredDriveFile file) {
        requireDriveFile(file);
        store.retag(file.bucket(), file.objectKey(), DRIVE_PENDING);
        LOG.info("Drive file released: bucket={} key={}", file.bucket(), file.objectKey());
    }

    private void requireDriveFile(StoredDriveFile file) {
        if (!properties.s3().bucket().equals(file.bucket()) || !file.objectKey().startsWith(DRIVE_PREFIX)) {
            throw new IllegalArgumentException("Not a Drive file: " + file.bucket() + "/" + file.objectKey());
        }
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public KeptImage keepProfileImage(UUID ownerId, UUID uploadId, String targetKey) {
        requireProfileKey(targetKey);
        MediaAssetInput resolved = resolveAndRegister(UploadPurpose.PROFILE_IMAGE, ownerId, uploadId, "image",
                List.copyOf(purposes.mimeTypes(UploadPurpose.PROFILE_IMAGE).keySet()), "image/");
        MediaAsset asset = assets.findById(resolved.assetId())
                .orElseThrow(() -> new IllegalStateException("Profile image is not registered: " + uploadId));
        MediaJobInput source = resolved.input();
        long maxBytes = purposes.maxBytes(UploadPurpose.PROFILE_IMAGE, "image");
        HardenedImage image = hardenedImage(source, asset.getMimeType(), maxBytes, "uploadIds", reason -> {
            LOG.info("Profile image refused: bucket={} key={} reason={}", source.bucket(), source.objectKey(), reason);
            return new UploadRejectedException("uploadIds", new LocalizedMessage("upload.attachmentNotImage"));
        });
        String bucket = properties.s3().bucket();
        store.put(bucket, targetKey, image.contentType(), image.bytes(), PROFILE_RELEASED);
        LOG.info("Profile image kept pending: bucket={} key={} bytes={}", bucket, targetKey, image.bytes().length);
        return new KeptImage(bucket, targetKey, image.contentType(), image.bytes().length,
                Math.toIntExact(image.dimensions().width()), Math.toIntExact(image.dimensions().height()));
    }

    @Override
    public void confirmProfileImages(List<String> objectKeys) {
        retagProfileImages(objectKeys, PROFILE_IMAGE_TAG, "confirmed");
    }

    @Override
    public void releaseProfileImages(List<String> objectKeys) {
        retagProfileImages(objectKeys, PROFILE_RELEASED, "released");
    }

    private void retagProfileImages(List<String> objectKeys, String retention, String outcome) {
        objectKeys.forEach(MediaJobsImpl::requireProfileKey);
        String bucket = properties.s3().bucket();
        RuntimeException first = null;
        for (String key : objectKeys) {
            try {
                store.retag(bucket, key, retention);
                LOG.info("Profile image {}: bucket={} key={}", outcome, bucket, key);
            } catch (RuntimeException e) {
                LOG.warn("Profile image retag failed: bucket={} key={} retention={} error={}", bucket, key,
                        retention, e.getClass().getSimpleName());
                if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    private static void requireProfileKey(String key) {
        if (key == null || !key.startsWith(PROFILE_PREFIX) || key.length() == PROFILE_PREFIX.length()
                || key.endsWith("/") || key.contains("..")) {
            throw new IllegalArgumentException("Profile images live only under " + PROFILE_PREFIX + ": " + key);
        }
    }

    /** An image ready to be written: its metadata stripped, typed by what its bytes are. */
    private record HardenedImage(byte[] bytes, String contentType, ImageHardening.Dimensions dimensions,
            String fingerprint) {
    }

    /**
     * Reads the upload and returns it stripped of metadata, whatever the content-check switch says: the
     * format comes from the bytes and must be the declared type, the header must parse and hold at most
     * {@value ImageHardening#MAX_PIXELS} pixels. Each failure but the pixel cap goes through {@code notAnImage},
     * which receives the reason to log; an object that grew past {@code maxBytes} since it was granted is one.
     */
    private HardenedImage hardenedImage(MediaJobInput source, String declaredType, long maxBytes,
            String pixelCapField, java.util.function.Function<String, UploadRejectedException> notAnImage) {
        byte[] bytes = store.read(source.bucket(), source.objectKey(), Math.toIntExact(maxBytes));
        if (bytes.length > maxBytes) {
            throw notAnImage.apply("over " + maxBytes + " bytes");
        }
        ImageHardening.ImageFormat format = ImageHardening.detect(bytes)
                .orElseThrow(() -> notAnImage.apply("content is not an image"));
        if (!format.mimeType().equals(declaredType)) {
            throw notAnImage.apply("content is " + format.mimeType() + ", not " + declaredType);
        }
        ImageHardening.Dimensions dimensions = ImageHardening.dimensions(format, bytes)
                .orElseThrow(() -> notAnImage.apply("unreadable " + format + " header"));
        if (!ImageHardening.withinPixelCap(dimensions)) {
            LOG.info("Image refused: bucket={} key={} width={} height={}", source.bucket(), source.objectKey(),
                    dimensions.width(), dimensions.height());
            throw new UploadRejectedException(pixelCapField, new LocalizedMessage("upload.imageTooLarge"));
        }
        byte[] stripped = ImageHardening.strip(format, bytes)
                .orElseThrow(() -> notAnImage.apply("unreadable " + format + " body"));
        return new HardenedImage(stripped, format.mimeType(), dimensions, sha256(bytes));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    /** The MIME type of an image prefix {@link ContentSniffer} already accepted as an image. */
    private static String sniffedImageType(byte[] prefix) {
        if (prefix[0] == (byte) 0x89) {
            return "image/png";
        }
        if (prefix[0] == (byte) 0xFF) {
            return "image/jpeg";
        }
        return "image/webp";
    }

    /** The refused copy keeps its pending tag and expires; the backend may not delete in the media bucket. */
    private static UploadRejectedException refusedAttachment(String bucket, String key, String reason) {
        LOG.info("Attachment refused: bucket={} key={} reason={}", bucket, key, reason);
        return new UploadRejectedException("uploadIds", new LocalizedMessage("upload.attachmentNotImage"));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindRunInputs(UUID runId, List<MediaAssetInput> copies) {
        bind(runId, copies, MAX_BOUND_INPUTS);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindRunSources(UUID runId, List<MediaAssetInput> copies) {
        bind(runId, copies, MAX_RUN_SOURCES);
    }

    private void bind(UUID runId, List<MediaAssetInput> copies, int limit) {
        requireBindable(copies, limit);
        Instant now = Instant.now();
        List<MediaAssetBinding> rows = new java.util.ArrayList<>();
        Set<UUID> owners = new java.util.HashSet<>();
        for (int index = 0; index < copies.size(); index++) {
            MediaAssetInput copy = copies.get(index);
            MediaJobInput input = copy.input();
            if (!properties.s3().bucket().equals(input.bucket())
                    || !runInputKey(runId, input.key()).equals(input.objectKey())) {
                throw new IllegalArgumentException("Only a copy under the run's inputs can be bound: " + input.key());
            }
            owners.add(assets.findById(copy.assetId())
                    .orElseThrow(() -> new IllegalArgumentException("A bound copy needs a registered upload: "
                            + input.key()))
                    .getOwnerId());
            rows.add(new MediaAssetBinding(runId, input.key(), copy.assetId(), (short) index, now));
        }
        if (owners.size() != 1) {
            throw new IllegalArgumentException("A run's bound inputs must belong to one owner");
        }
        bindings.saveAll(rows);
        events.publishEvent(new RunInputsBound(runId, owners.iterator().next()));
    }

    private static void requireBindable(List<MediaAssetInput> inputs, int limit) {
        if (inputs == null || inputs.isEmpty() || inputs.size() > limit) {
            throw new IllegalArgumentException("A run must bind between 1 and " + limit + " assets");
        }
    }

    private static String runInputKey(UUID runId, String bindingKey) {
        return "runs/" + runId + "/inputs/" + bindingKey;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerOutputs(UUID ownerId, UUID runId, UUID runStepId, int stepOrder, short attempt,
            List<MediaOutput> outputs) {
        if (outputs == null || outputs.isEmpty()) {
            return;
        }
        String expectedPrefix = MediaJob.outputPrefix(runId, stepOrder, attempt);
        // A job dispatched before the attempt-scoped prefix landed still writes under
        // runs/<run>/steps/<n>/. Only attempt 1 ever used that shape, so accepting it there cannot let
        // one attempt overwrite another's outputs.
        String legacyPrefix = attempt == 1 ? MediaJob.outputPrefix(runId, stepOrder) : null;
        Instant now = Instant.now();
        UUID spaceId = personalSpaces.personalSpaceOf(ownerId);
        List<MediaAsset> registered = outputs.stream().map(output -> {
            if (!properties.s3().bucket().equals(output.bucket())
                    || !(MediaJob.isBelow(expectedPrefix, output.objectKey())
                            || legacyPrefix != null && MediaJob.isBelow(legacyPrefix, output.objectKey()))) {
                throw new IllegalArgumentException("Worker output is outside the current run prefix");
            }
            return new MediaAsset(UUID.randomUUID(), ownerId, spaceId, MediaProperties.Upload.kindOf(output.mime()),
                    output.bucket(), output.objectKey(), output.mime(), output.bytes(), null, runStepId, attempt, now);
        }).toList();
        assets.saveAll(registered);
    }

    private MediaAssetInput resolveAndRegister(UploadPurpose purpose, UUID ownerId, UUID uploadId, String inputKey,
            List<String> allowedExtensions, String requiredMimePrefix) {
        MediaAsset asset = registerUpload(purpose, ownerId, uploadId, allowedExtensions, requiredMimePrefix);
        return new MediaAssetInput(asset.getId(),
                new MediaJobInput(inputKey, asset.getBucket(), asset.getObjectKey()));
    }

    private MediaAsset registerUpload(UploadPurpose purpose, UUID ownerId, UUID uploadId,
            List<String> allowedExtensions, String requiredMimePrefix) {
        String bucket = properties.s3().uploadBucket();
        String key = purposes.objectKey(purpose, ownerId, uploadId);
        Optional<MediaAsset> existing = assets.findById(uploadId);
        if (existing.isPresent() && !existing.orElseThrow().getOwnerId().equals(ownerId)) {
            throw refused(bucket, key, "another owner", new LocalizedMessage("upload.again"));
        }
        S3MediaStore.StoredObject stored = store.head(bucket, key)
                .orElseThrow(() -> refused(bucket, key, "no object", new LocalizedMessage("upload.again")));
        String contentType = realTypeOf(bucket, key, stored);
        Map<String, String> mimeTypes = purposes.mimeTypes(purpose);
        if (allowedExtensions.stream().map(mimeTypes::get).noneMatch(type -> type.equals(contentType))) {
            throw refused(bucket, key, "type " + contentType, typeDetail(allowedExtensions));
        }
        if (requiredMimePrefix != null && !contentType.startsWith(requiredMimePrefix)) {
            throw new UploadRejectedException("uploadIds", new LocalizedMessage("upload.notAnImage"));
        }
        String kind = MediaProperties.Upload.kindOf(contentType);
        if (stored.size() < 1 || stored.size() > purposes.maxBytes(purpose, kind)) {
            throw refused(bucket, key, stored.size() + " bytes", purposes.sizeDetail(purpose, kind));
        }
        MediaAsset asset = existing.orElse(null);
        if (asset == null) {
            UUID spaceId = personalSpaces.personalSpaceOf(ownerId);
            Instant now = Instant.now();
            // Two calls can register one upload at once: the insert of the second one does nothing, without an
            // error that would abort a caller's transaction, and it reads the first one's row.
            assets.insertIfAbsent(uploadId, ownerId, spaceId, kind, bucket, key, contentType, stored.size(),
                    stored.checksum(), now);
            asset = assets.findById(uploadId).orElseGet(() -> new MediaAsset(uploadId, ownerId, spaceId, kind, bucket,
                    key, contentType, stored.size(), stored.checksum(), now));
            if (!asset.getOwnerId().equals(ownerId)) {
                throw refused(bucket, key, "another owner", new LocalizedMessage("upload.again"));
            }
        }
        asset.refresh(contentType, stored.size(), stored.checksum());
        assets.save(asset);
        return asset;
    }

    /** An image's stored type only repeats its file extension, so a format its first bytes show wins over it. */
    private String realTypeOf(String bucket, String key, S3MediaStore.StoredObject stored) {
        String declared = stored.contentType();
        // The store fails a ranged read of an empty object; the caller's size check refuses it instead.
        if (declared == null || !declared.startsWith("image/") || stored.size() < 1) {
            return declared;
        }
        return store.readPrefix(bucket, key, ContentSniffer.PREFIX_LENGTH)
                .flatMap(ImageHardening::detect)
                .map(ImageHardening.ImageFormat::mimeType)
                .orElse(declared);
    }

    /**
     * Sniffs the run's copy rather than the upload: the upload's presigned URL stays valid after the run
     * starts, while the copy is out of the member's reach. A refused copy stays under the run prefix until
     * the media bucket's run-input lifecycle rule expires it; the backend may not delete there.
     */
    private void checkContent(UUID assetId, String bucket, String key) {
        String kind = assets.findById(assetId)
                .orElseThrow(() -> new IllegalStateException("Bound asset is not registered: " + assetId))
                .getKind();
        checkContent(kind, bucket, key);
    }

    private void checkContent(String kind, String bucket, String key) {
        byte[] prefix = store.readPrefix(bucket, key, ContentSniffer.PREFIX_LENGTH)
                .orElseThrow(() -> refused(bucket, key, "gone before the content check",
                        new LocalizedMessage("upload.again")));
        if (!ContentSniffer.matches(kind, prefix)) {
            throw refused(bucket, key, "content is not " + kind, invalidContentDetail(kind));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<RunInput> runInputs(UUID runId) {
        String bucket = properties.s3().bucket();
        List<RunInput> inputs = new ArrayList<>();
        for (MediaAssetBinding binding : bindings.findByRunIdOrderByPositionAsc(runId)) {
            Optional<MediaAsset> asset = assets.findById(binding.getAssetId());
            if (asset.isEmpty()) {
                LOG.warn("Run input skipped, its asset is not registered: runId={} bindingKey={} assetId={}",
                        runId, binding.getBindingKey(), binding.getAssetId());
                continue;
            }
            String bindingKey = binding.getBindingKey();
            String mimeType = asset.get().getMimeType();
            String objectKey = effectiveRunInputKey(bucket, runId, bindingKey, asset.get());
            MediaDownload download = presignedGet(bucket, objectKey,
                    "input-" + bindingKey + "." + extensionOf(mimeType));
            inputs.add(new RunInput(bindingKey, asset.get().getKind(), mimeType, download.url(),
                    download.expiresAt()));
        }
        return inputs;
    }

    private String extensionOf(String mimeType) {
        return properties.upload().mimeTypes().entrySet().stream()
                .filter(entry -> entry.getValue().equals(mimeType))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse("bin");
    }

    @Override
    public boolean isDownloadable(String bucket) {
        return properties.s3().bucket().equals(bucket);
    }

    @Override
    public MediaDownload presignedGet(String bucket, String key, String fileName) {
        if (!isDownloadable(bucket)) {
            throw new IllegalArgumentException("Only objects in the media bucket are downloadable, not " + bucket);
        }
        // The name goes into Content-Disposition as a quoted-string; anything else would need RFC 6266 encoding.
        if (!PLAIN_FILE_NAME.matcher(fileName).matches()) {
            throw new IllegalArgumentException("Not a plain file name: " + fileName.replaceAll("\\p{Cntrl}", "?"));
        }
        S3MediaStore.PresignedGet get = store.presignGet(bucket, key, "attachment; filename=\"" + fileName + "\"",
                properties.presignTtl());
        LOG.info("Download URL issued: bucket={} key={} expiresAt={}", bucket, key, get.expiresAt());
        return new MediaDownload(get.url(), get.expiresAt());
    }

    @Override
    public InputStream openDownloadable(String bucket, String key) {
        if (!isDownloadable(bucket)) {
            throw new IllegalArgumentException("Only objects in the media bucket are readable, not " + bucket);
        }
        try {
            return store.open(bucket, key);
        } catch (NoSuchKeyException e) {
            LOG.warn("Stored output gone: bucket={} key={}", bucket, key, e);
            throw new MediaObjectMissingException("The object store has no such file", e);
        } catch (SdkException e) {
            LOG.warn("Stored output not opened: bucket={} key={}", bucket, key, e);
            throw new MediaStoreUnavailableException("The object store did not serve the step's file", e);
        }
    }

    @Override
    public MediaOutput putRunObject(UUID runId, int stepOrder, String name, String mime, byte[] bytes) {
        if (!PLAIN_FILE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Not a plain file name: " + name.replaceAll("\\p{Cntrl}", "?"));
        }
        String bucket = properties.s3().uploadBucket();
        String key = MediaJob.outputPrefix(runId, stepOrder) + name;
        try {
            store.put(bucket, key, mime, bytes);
        } catch (SdkException e) {
            // The message may reach a step's error message; where the object was going stays in the log.
            LOG.warn("Run object not stored: bucket={} key={} bytes={}", bucket, key, bytes.length, e);
            throw new MediaStoreUnavailableException("The object store did not take the step's file", e);
        }
        LOG.info("Run object stored: bucket={} key={} bytes={}", bucket, key, bytes.length);
        return new MediaOutput(name, bucket, key, mime, (long) bytes.length, null);
    }

    @Override
    public MediaOutput putStepOutput(UUID runId, int stepOrder, int attempt, String name, String mime,
            byte[] bytes) {
        if (!PLAIN_FILE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Not a plain file name: " + name.replaceAll("\\p{Cntrl}", "?"));
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("A step attempt starts at 1, not " + attempt);
        }
        if (bytes.length == 0) {
            throw new IllegalArgumentException("A step output has at least one byte");
        }
        String bucket = properties.s3().bucket();
        String key = MediaJob.outputPrefix(runId, stepOrder, attempt) + name;
        try {
            store.put(bucket, key, mime, bytes);
        } catch (SdkException e) {
            // The message may reach a step's error message; where the object was going stays in the log.
            LOG.warn("Step output not stored: bucket={} key={} bytes={}", bucket, key, bytes.length, e);
            throw new MediaStoreUnavailableException("The object store did not take the step's file", e);
        }
        LOG.info("Step output stored: bucket={} key={} bytes={}", bucket, key, bytes.length);
        return new MediaOutput(name, bucket, key, mime, (long) bytes.length, null);
    }

    @Override
    public MediaOutput copyRunObject(UUID runId, int stepOrder, MediaJobInput source, String name) {
        if (!PLAIN_FILE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Not a plain file name: " + name.replaceAll("\\p{Cntrl}", "?"));
        }
        String bucket = properties.s3().bucket();
        if (!bucket.equals(source.bucket()) || !MediaJob.isBelow("runs/" + runId + "/", source.objectKey())) {
            throw new IllegalArgumentException("Only an object of the run in the media bucket can be copied: "
                    + source.key());
        }
        // The backend's store policy holds no tagging grant under a step's attempts; the untagged copy
        // matches no lifecycle rule, so it lives as long as a worker output.
        String key = MediaJob.outputPrefix(runId, stepOrder, 1) + name;
        Optional<S3MediaStore.StoredObject> copy;
        try {
            store.copyWithoutTags(bucket, source.objectKey(), bucket, key);
            copy = store.head(bucket, key);
        } catch (SdkException | IllegalStateException e) {
            // The message may reach a step's error message; where the object was going stays in the log.
            LOG.warn("Run object not copied: bucket={} key={} source={}", bucket, key, source.objectKey(), e);
            throw new MediaStoreUnavailableException("The object store did not take the step's file", e);
        }
        if (copy.isEmpty()) {
            LOG.warn("Run object not found after its copy: bucket={} key={} source={}", bucket, key,
                    source.objectKey());
            throw new MediaStoreUnavailableException("The object store did not take the step's file", null);
        }
        LOG.info("Run object copied: bucket={} key={} bytes={}", bucket, key, copy.get().size());
        return new MediaOutput(name, bucket, key, copy.get().contentType(), copy.get().size(), null);
    }

    private static UploadRejectedException refused(String bucket, String key, String reason,
            LocalizedMessage detail) {
        LOG.info("Upload refused at run start: bucket={} key={} reason={}", bucket, key, reason);
        return new UploadRejectedException("uploadId", detail);
    }

    /** Only reached after the size check, which refuses every kind but video, audio and image. */
    private LocalizedMessage invalidContentDetail(String kind) {
        return invalidContentDetail(UploadPurpose.RUN_INPUT, kind);
    }

    private LocalizedMessage invalidContentDetail(UploadPurpose purpose, String kind) {
        String formats = purposes.formats(purpose, kind);
        return switch (kind) {
            case "video" -> new LocalizedMessage("upload.invalidVideo", formats);
            case "audio" -> new LocalizedMessage("upload.invalidAudio", formats);
            case MediaProperties.Upload.DOCUMENT -> new LocalizedMessage("upload.invalidDocument", formats);
            default -> new LocalizedMessage("upload.invalidImage", formats);
        };
    }

    private static LocalizedMessage typeDetail(List<String> allowedExtensions) {
        List<String> extensions = allowedExtensions.stream().map(e -> "." + e).toList();
        return extensions.size() == 1
                ? new LocalizedMessage("upload.typeOne", extensions.getFirst())
                : new LocalizedMessage("upload.typeMany",
                        String.join(", ", extensions.subList(0, extensions.size() - 1)), extensions.getLast());
    }
}

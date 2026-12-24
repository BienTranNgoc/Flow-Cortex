package com.flowcortex.media.application;

import com.flowcortex.media.api.BoundRunInput;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.RegistrableMedia;
import com.flowcortex.media.api.StoredMediaFile;
import com.flowcortex.media.domain.MediaAsset;
import com.flowcortex.media.domain.MediaAssetBinding;
import com.flowcortex.media.infrastructure.MediaAssetBindingRepository;
import com.flowcortex.media.infrastructure.MediaAssetRepository;
import com.flowcortex.media.infrastructure.S3MediaStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

@Service
class RegistrableMediaImpl implements RegistrableMedia {

    private static final Logger LOG = LoggerFactory.getLogger(RegistrableMediaImpl.class);
    private static final Pattern RUN_INPUT_KEY = Pattern.compile(
            "runs/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/inputs/[^/]+");
    /** Retention tag value the media bucket's lifecycle rules leave alone. */
    private static final String KEPT = "asset";
    private static final Pattern LIBRARY_KEY = Pattern.compile(
            "drive/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                    + "/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    /** The tag a Drive or library file carries until it is confirmed, and again once it is released. */
    private static final String LIBRARY_RELEASED = "drive-pending";

    private final S3MediaStore store;
    private final MediaAssetRepository assets;
    private final MediaAssetBindingRepository bindings;
    private final MediaProperties properties;

    RegistrableMediaImpl(S3MediaStore store, MediaAssetRepository assets, MediaAssetBindingRepository bindings,
            MediaProperties properties) {
        this.store = store;
        this.assets = assets;
        this.bindings = bindings;
        this.properties = properties;
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredMediaFile> stepOutputs(UUID runStepId, short attempt) {
        String mediaBucket = properties.s3().bucket();
        return assets.findBySourceRunStepIdAndSourceAttempt(runStepId, attempt).stream()
                .sorted(Comparator.comparing(MediaAsset::getObjectKey))
                .map(asset -> new StoredMediaFile(asset.getId(), asset.getOwnerId(), asset.getKind(),
                        asset.getBucket(), asset.getObjectKey(), asset.getMimeType(), asset.getBytes(),
                        mediaBucket.equals(asset.getBucket())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<BoundRunInput> boundInputs(UUID runId) {
        String mediaBucket = properties.s3().bucket();
        List<BoundRunInput> inputs = new ArrayList<>();
        for (MediaAssetBinding binding : bindings.findByRunIdOrderByPositionAsc(runId)) {
            Optional<MediaAsset> upload = assets.findById(binding.getAssetId());
            if (upload.isEmpty()) {
                LOG.warn("Bound upload has no asset row: runId={} bindingKey={} assetId={}", runId,
                        binding.getBindingKey(), binding.getAssetId());
                continue;
            }
            MediaAsset asset = upload.get();
            String objectKey = MediaJobsImpl.effectiveRunInputKey(mediaBucket, runId, binding.getBindingKey(), asset);
            inputs.add(new BoundRunInput(asset.getId(), asset.getOwnerId(), binding.getBindingKey(),
                    asset.getKind(), mediaBucket, objectKey, asset.getMimeType()));
        }
        return inputs;
    }

    @Override
    public OptionalLong keepRunInput(String bucket, String objectKey) {
        requireRunInputKey(bucket, objectKey);
        try {
            Optional<S3MediaStore.StoredObject> copy = store.head(bucket, objectKey);
            if (copy.isEmpty()) {
                return OptionalLong.empty();
            }
            store.retag(bucket, objectKey, KEPT);
            return OptionalLong.of(copy.get().size());
        } catch (NoSuchKeyException e) {
            return OptionalLong.empty();
        } catch (SdkException e) {
            LOG.warn("Keeping a run input failed: bucket={} key={}", bucket, objectKey, e);
            throw new MediaStoreUnavailableException("The object store did not keep the run input", e);
        }
    }

    @Override
    public void releaseRunInput(String bucket, String objectKey) {
        requireRunInputKey(bucket, objectKey);
        try {
            store.retag(bucket, objectKey, S3MediaStore.RUN_INPUT_RETENTION);
        } catch (NoSuchKeyException e) {
            LOG.debug("Run input already gone, nothing to release: bucket={} key={}", bucket, objectKey);
        } catch (SdkException e) {
            LOG.warn("Releasing a run input failed: bucket={} key={}", bucket, objectKey, e);
            throw new MediaStoreUnavailableException("The object store did not release the run input", e);
        }
    }

    @Override
    public void releaseLibraryFile(String bucket, String objectKey) {
        if (!properties.s3().bucket().equals(bucket) || objectKey == null
                || !LIBRARY_KEY.matcher(objectKey).matches()) {
            throw new IllegalArgumentException("Not a library file: " + bucket + "/" + objectKey);
        }
        try {
            store.retag(bucket, objectKey, LIBRARY_RELEASED);
        } catch (NoSuchKeyException e) {
            LOG.debug("Library file already gone, nothing to release: bucket={} key={}", bucket, objectKey);
        } catch (SdkException e) {
            LOG.warn("Releasing a library file failed: bucket={} key={}", bucket, objectKey, e);
            throw new MediaStoreUnavailableException("The object store did not release the library file", e);
        }
    }

    private void requireRunInputKey(String bucket, String objectKey) {
        if (!properties.s3().bucket().equals(bucket) || objectKey == null
                || !RUN_INPUT_KEY.matcher(objectKey).matches()) {
            throw new IllegalArgumentException("Only a run's input copy can be kept or released: " + bucket + "/"
                    + objectKey);
        }
    }
}

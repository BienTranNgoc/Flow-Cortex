package com.flowcortex.asset.application;

import com.flowcortex.asset.domain.AssetFileNames;
import com.flowcortex.asset.domain.AssetRequestRejected;
import com.flowcortex.asset.domain.NewSpaceAsset;
import com.flowcortex.asset.infrastructure.SpaceAssetStore;
import com.flowcortex.asset.infrastructure.SpaceAssetStore.InsertOutcome;
import com.flowcortex.asset.infrastructure.SpaceAssetStore.LibraryUpload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.StoredDriveFile;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Files a member uploads straight into the library. The file is copied before its row is written, outside any
 * transaction (a video copy can take minutes). The row is written together with {@link LibraryFileKept}, whose
 * listener confirms the copy after the commit, so a confirmed copy always has a row, a row is never forgotten
 * pending, and no request removes a row it has written. Every save copies to its own key, so two saves of one
 * upload never overwrite each other. Logs carry ids and outcome codes, never file names.
 */
@Service
public class AssetUploads {

    private static final Logger LOG = LoggerFactory.getLogger(AssetUploads.class);
    private static final String SOURCE_LIBRARY = "library";
    private static final String QUOTA_EXCEEDED = "asset.uploadQuotaExceeded";
    private static final long MEGABYTE = 1024L * 1024;

    /** The asset an upload is; {@code existed} when an earlier save made it. */
    public record Created(UUID assetId, boolean existed) {
    }

    private final MediaJobs mediaJobs;
    private final SpaceAssetStore assets;
    private final AssetLibraryProperties properties;

    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    AssetUploads(MediaJobs mediaJobs, SpaceAssetStore assets, AssetLibraryProperties properties,
            ApplicationEventPublisher events, PlatformTransactionManager transactionManager) {
        this.mediaJobs = mediaJobs;
        this.assets = assets;
        this.properties = properties;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * A signed URL for one file. The storage check here only spares the member a pointless upload; the binding
     * one runs when the file is saved.
     *
     * @throws com.flowcortex.media.api.UploadRejectedException for a type or size the library does not take
     * @throws ConflictException 409 {@code asset.uploadQuotaExceeded} when the file does not fit
     * @throws LocalizedStatusException 503 {@code media.disabled}
     */
    public UploadGrant requestUpload(UUID userId, UUID spaceId, String fileName, long size) {
        requireMedia();
        UploadGrant grant = mediaJobs.prepareUpload(UploadPurpose.LIBRARY_ASSET, userId, fileName, size);
        long used = assets.uploadedBytes(spaceId);
        if (size > properties.uploadMaxBytesPerSpace() - used) {
            LOG.info("asset.upload.request space={} outcome=quota_exceeded", spaceId);
            throw quotaExceeded(used);
        }
        return grant;
    }

    /**
     * Makes the upload an asset of the space, or answers with the one it already is.
     *
     * @throws com.flowcortex.media.api.UploadRejectedException when the upload is missing, another member's, or
     *         not the file its name claims
     * @throws ConflictException 409 {@code asset.uploadQuotaExceeded}
     * @throws com.flowcortex.shared.web.NotFoundException 404 {@code asset.notFound} when the asset it became is in
     *         the Trash
     * @throws LocalizedStatusException 503 {@code media.disabled} or {@code asset.storeUnavailable}
     */
    public Created create(UUID userId, UUID spaceId, UUID uploadId, String fileName) {
        requireMedia();
        Optional<LibraryUpload> existing = assets.findLibraryUpload(spaceId, userId, uploadId);
        if (existing.isPresent()) {
            return answer(spaceId, existing.get());
        }
        UUID assetId = UUID.randomUUID();
        StoredDriveFile file;
        try {
            file = mediaJobs.keepLibraryFile(userId, uploadId, spaceId, assetId);
        } catch (MediaStoreUnavailableException e) {
            LOG.warn("asset.upload.create space={} upload={} outcome=store_unavailable", spaceId, uploadId, e);
            throw storeUnavailable();
        }
        InsertOutcome outcome;
        try {
            outcome = insert(row(assetId, spaceId, userId, uploadId, fileName, file));
        } catch (RuntimeException e) {
            release(assetId, file);
            throw e;
        }
        return switch (outcome) {
            case INSERTED -> {
                LOG.info("asset.upload.create space={} asset={} outcome=created", spaceId, assetId);
                yield new Created(assetId, false);
            }
            case FULL -> {
                release(assetId, file);
                LOG.info("asset.upload.create space={} upload={} outcome=quota_exceeded", spaceId, uploadId);
                throw quotaExceeded(assets.uploadedBytes(spaceId));
            }
            case EXISTS -> {
                release(assetId, file);
                yield answer(spaceId, assets.findLibraryUpload(spaceId, userId, uploadId)
                        .orElseThrow(SpaceAssetLibrary::notFound));
            }
        };
    }

    private Created answer(UUID spaceId, LibraryUpload existing) {
        if (existing.trashed()) {
            LOG.info("asset.upload.create space={} asset={} outcome=trashed", spaceId, existing.id());
            throw SpaceAssetLibrary.notFound();
        }
        LOG.info("asset.upload.create space={} asset={} outcome=exists", spaceId, existing.id());
        return new Created(existing.id(), true);
    }

    private static NewSpaceAsset row(UUID assetId, UUID spaceId, UUID userId, UUID uploadId, String fileName,
            StoredDriveFile file) {
        String title = AssetFileNames.uploadTitle(fileName, file.mimeType());
        if (title.isEmpty()) {
            throw new AssetRequestRejected("fileName");
        }
        return new NewSpaceAsset(assetId, spaceId, userId, uploadId, SOURCE_LIBRARY, file.kind(), title, title, 1,
                file.bucket(), file.objectKey(), file.mimeType(), file.bytes(), null, null, null, null);
    }

    /** The row and the confirmation it owes its file commit together or not at all. */
    private InsertOutcome insert(NewSpaceAsset asset) {
        return transaction.execute(status -> {
            InsertOutcome outcome = assets.insertUploadWithinQuota(asset, properties.uploadMaxBytesPerSpace());
            if (outcome == InsertOutcome.INSERTED) {
                events.publishEvent(new LibraryFileKept(asset.id()));
            }
            return outcome;
        });
    }

    private void release(UUID assetId, StoredDriveFile file) {
        try {
            mediaJobs.releaseDriveFile(file);
        } catch (RuntimeException e) {
            LOG.warn("asset.upload.release asset={} outcome=left_pending", assetId, e);
        }
    }

    private void requireMedia() {
        if (!mediaJobs.isEnabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
        }
    }

    private ConflictException quotaExceeded(long used) {
        long max = properties.uploadMaxBytesPerSpace();
        return new ConflictException(new LocalizedMessage(QUOTA_EXCEEDED, Math.max(0, max - used) / MEGABYTE,
                max / MEGABYTE), QUOTA_EXCEEDED);
    }

    private static LocalizedStatusException storeUnavailable() {
        return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                new LocalizedMessage("asset.storeUnavailable"));
    }
}

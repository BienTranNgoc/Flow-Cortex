package com.flowcortex.asset.application;

import com.flowcortex.asset.infrastructure.SpaceAssetStore;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.StoredDriveFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * After a direct upload's row commits, confirms its file. The row stays locked while the file is tagged, so a
 * purge cannot pass between the check and the tag: it waits, and releases the file after this. An object store
 * failure escapes, so the publication stays incomplete and the registry resubmits it.
 */
@Component
class LibraryFileKeptListener {

    private static final Logger LOG = LoggerFactory.getLogger(LibraryFileKeptListener.class);

    private final SpaceAssetStore assets;
    private final MediaJobs mediaJobs;

    LibraryFileKeptListener(SpaceAssetStore assets, MediaJobs mediaJobs) {
        this.assets = assets;
        this.mediaJobs = mediaJobs;
    }

    @ApplicationModuleListener
    void on(LibraryFileKept event) {
        StoredDriveFile file = assets.lockLibraryFile(event.assetId()).orElse(null);
        if (file == null) {
            LOG.info("asset.fileKeep outcome=purged assetId={}", event.assetId());
            return;
        }
        mediaJobs.confirmDriveFile(file);
        LOG.info("asset.fileKeep outcome=confirmed assetId={}", event.assetId());
    }
}

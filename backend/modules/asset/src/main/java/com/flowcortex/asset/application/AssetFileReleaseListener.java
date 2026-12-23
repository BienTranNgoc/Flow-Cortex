package com.flowcortex.asset.application;

import com.flowcortex.media.api.RegistrableMedia;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * After a purge commits, hands a run input's copy back to the run-input retention and marks a direct upload's
 * file, the one under {@code drive/}, pending. An object store failure escapes, so the publication stays
 * incomplete and the registry resubmits it.
 */
@Component
class AssetFileReleaseListener {

    private static final Logger LOG = LoggerFactory.getLogger(AssetFileReleaseListener.class);

    private final RegistrableMedia media;

    AssetFileReleaseListener(RegistrableMedia media) {
        this.media = media;
    }

    @ApplicationModuleListener
    void on(AssetFileReleaseRequested event) {
        try {
            if (event.objectKey().startsWith("drive/")) {
                media.releaseLibraryFile(event.bucket(), event.objectKey());
            } else {
                media.releaseRunInput(event.bucket(), event.objectKey());
            }
        } catch (IllegalArgumentException rejected) {
            // A key of neither shape never becomes one on a retry, so the publication completes.
            LOG.warn("asset.fileRelease outcome=rejected assetId={}", event.assetId());
            return;
        }
        LOG.info("asset.fileRelease outcome=released assetId={}", event.assetId());
    }
}

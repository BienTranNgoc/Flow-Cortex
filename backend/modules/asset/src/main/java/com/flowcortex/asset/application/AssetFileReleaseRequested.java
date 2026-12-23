package com.flowcortex.asset.application;

import java.util.UUID;

/**
 * A run-input or direct-upload asset was purged: its stored file is no longer kept by a library asset and goes back
 * to expiry. Published in the purge transaction, so a rolled-back purge releases nothing.
 */
public record AssetFileReleaseRequested(UUID assetId, String bucket, String objectKey) {
}

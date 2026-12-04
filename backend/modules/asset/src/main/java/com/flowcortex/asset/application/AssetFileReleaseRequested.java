package com.flowcortex.asset.application;

import java.util.UUID;

/**
 * An upload asset was purged: its stored copy is no longer kept by a library asset and goes back to the run-input
 * retention. Published in the purge transaction, so a rolled-back purge releases nothing.
 */
public record AssetFileReleaseRequested(UUID assetId, String bucket, String objectKey) {
}

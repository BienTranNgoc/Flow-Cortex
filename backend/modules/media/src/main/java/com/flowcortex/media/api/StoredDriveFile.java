package com.flowcortex.media.api;

/**
 * A file kept under {@code drive/} of the media bucket for a Drive item or a direct library upload: where it
 * lives, a plain server-chosen file name for downloads, its type, the size of the stored (hardened) bytes and
 * its kind ({@code video}, {@code audio}, {@code image} or, for a library upload only, {@code document}).
 */
public record StoredDriveFile(String bucket, String objectKey, String fileName, String mimeType, long bytes,
        String kind) {
}

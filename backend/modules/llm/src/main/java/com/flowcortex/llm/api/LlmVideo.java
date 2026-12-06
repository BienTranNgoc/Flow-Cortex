package com.flowcortex.llm.api;

import java.util.Set;

/**
 * One video sent with a slot JSON call. Only models of the Ark family can read it, so a Gemini model of the
 * slot's chain is left out of a call that carries one. The caller reads and bounds the bytes; the module
 * sends them inline up to a size limit and through the provider's file service above it.
 *
 * @param mimeType {@code video/mp4}, {@code video/quicktime} or {@code video/x-msvideo}
 * @param fps frames per second the model samples, positive
 */
public record LlmVideo(byte[] bytes, String mimeType, double fps) {

    private static final Set<String> MIME_TYPES = Set.of("video/mp4", "video/quicktime", "video/x-msvideo");

    public LlmVideo {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("video bytes must not be empty");
        }
        if (mimeType == null || !MIME_TYPES.contains(mimeType)) {
            throw new IllegalArgumentException("video mime type must be one of " + MIME_TYPES + ", got " + mimeType);
        }
        if (!(fps > 0)) {
            throw new IllegalArgumentException("video fps must be positive, got " + fps);
        }
    }
}

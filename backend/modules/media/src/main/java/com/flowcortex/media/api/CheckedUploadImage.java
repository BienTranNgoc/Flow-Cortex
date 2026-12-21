package com.flowcortex.media.api;

/** Validated image with metadata removed and a fingerprint of the original upload bytes. */
public record CheckedUploadImage(String mimeType, byte[] bytes, String fingerprint) { }

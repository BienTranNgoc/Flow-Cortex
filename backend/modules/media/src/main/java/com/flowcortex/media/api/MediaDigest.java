package com.flowcortex.media.api;

/** What a stored object holds: its SHA-256 in lowercase hex and its size. */
public record MediaDigest(String sha256, long bytes) {
}

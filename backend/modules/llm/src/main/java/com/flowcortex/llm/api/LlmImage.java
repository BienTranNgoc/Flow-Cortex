package com.flowcortex.llm.api;

import java.util.Set;

/** One labelled, validated image part sent to a vision slot. */
public record LlmImage(String label, String mimeType, byte[] bytes) {
    public LlmImage {
        if (label == null || label.isBlank() || bytes == null || bytes.length == 0 || mimeType == null
                || !Set.of("image/jpeg", "image/png", "image/webp").contains(mimeType)) {
            throw new IllegalArgumentException("invalid vision image");
        }
        bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    public int size() {
        return bytes.length;
    }
}

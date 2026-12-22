package com.flowcortex.llm.api.image;

import java.util.Objects;

/** One finished image: its bytes and media type, for example {@code image/png}. */
public record GeneratedImage(byte[] bytes, String mediaType) {

    public GeneratedImage {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(mediaType, "mediaType");
    }

    @Override
    public String toString() {
        return "GeneratedImage[" + bytes.length + " bytes, " + mediaType + "]";
    }
}

package com.flowcortex.llm.api.image;

import java.util.List;
import java.util.Objects;

/**
 * One image generation. Every field but {@code prompt} is optional: {@code null} (or an empty list) means the
 * caller did not set it, and the model's default applies.
 *
 * @param count          how many images, for a model that takes a count
 * @param outputFormat   {@code jpeg} or {@code png}, for a model that takes a format
 * @param magicPrompt    {@code AUTO}, {@code ON} or {@code OFF}, for a model that takes it
 * @param imageWeight    1 to 100, how close a remix stays to its reference image; needs a reference image
 */
public record ImageRequest(String prompt, String aspectRatio, Integer count, String outputFormat,
                           List<ReferenceImage> referenceImages, Long seed, String style, String magicPrompt,
                           String negativePrompt, Integer imageWeight) {

    public ImageRequest {
        Objects.requireNonNull(prompt, "prompt");
        referenceImages = referenceImages == null ? List.of() : List.copyOf(referenceImages);
    }

    /** A source image for an edit, as bytes and media type. */
    public record ReferenceImage(byte[] bytes, String mediaType) {

        public ReferenceImage {
            Objects.requireNonNull(bytes, "bytes");
            Objects.requireNonNull(mediaType, "mediaType");
        }

        @Override
        public String toString() {
            return "ReferenceImage[" + bytes.length + " bytes, " + mediaType + "]";
        }
    }
}

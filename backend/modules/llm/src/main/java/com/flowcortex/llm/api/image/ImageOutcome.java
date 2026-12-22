package com.flowcortex.llm.api.image;

import java.util.List;
import java.util.Objects;

/** What one {@link ImageGeneration#generate} call came to: the images, or one reason it produced none. */
public sealed interface ImageOutcome permits ImageOutcome.Generated, ImageOutcome.Failed {

    /** One to four images, in the order the vendor returned them. */
    record Generated(List<GeneratedImage> images) implements ImageOutcome {

        public Generated {
            images = List.copyOf(images);
            if (images.isEmpty() || images.size() > 4) {
                throw new IllegalArgumentException("a generation holds 1 to 4 images, got " + images.size());
            }
        }
    }

    /**
     * @param vendorStatus the vendor's HTTP status or code, or {@code null} when the call never got one
     * @param detail       a short description with every secret and query string removed, or {@code null}
     */
    record Failed(Reason reason, String vendorStatus, String detail) implements ImageOutcome {

        public Failed {
            Objects.requireNonNull(reason, "reason");
        }
    }

    enum Reason {
        /** The model key is unknown, or a parameter is outside the model's facts; no call was made. */
        INVALID_REQUEST,
        /** The provider has no key, or the vendor refused it (HTTP 401/403). */
        NOT_CONFIGURED,
        /** The vendor's safety policy refused the prompt, the references or the result. */
        CONTENT_REFUSED,
        /** The vendor finished without an image. */
        NO_RESULT,
        /** HTTP 429. */
        RATE_LIMITED,
        /** HTTP 5xx or a connection error, after the retries. */
        VENDOR_UNAVAILABLE,
        /** The vendor refused the request (HTTP 400, an unexpected 4xx, a failed job) or its answer was unusable. */
        VENDOR_REJECTED,
        /** The deadline passed. */
        TIMEOUT
    }
}

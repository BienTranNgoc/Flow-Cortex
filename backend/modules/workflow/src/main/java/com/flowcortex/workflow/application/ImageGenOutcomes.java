package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.image.ImageOutcome;

/**
 * The closed table from what an image step came to, to one failure code and one fixed English sentence. The port's
 * {@code detail} and {@code vendorStatus} never reach a message: the caller logs them, already redacted, or not
 * at all.
 */
final class ImageGenOutcomes {

    static final String IMAGE_CONFIG_INVALID = "image_config_invalid";
    static final String CAPABILITY_UNAVAILABLE = "provider_capability_unavailable";
    static final String IMAGE_REFUSED = "image_refused";
    static final String RESPONSE_INVALID = "provider_response_invalid";
    static final String QUOTA_EXCEEDED = "provider_quota_exceeded";
    static final String PROVIDER_UNAVAILABLE = "provider_unavailable";
    static final String REQUEST_FAILED = "provider_request_failed";
    static final String PROVIDER_TIMEOUT = "provider_timeout";
    static final String STORE_UNAVAILABLE = "store_unavailable";
    static final String MEDIA_DISABLED = "media_disabled";
    static final String INPUT_REJECTED = "input_rejected";

    private ImageGenOutcomes() {
    }

    /** The failure of a port answer that produced no image. */
    static StepFailedException of(ImageOutcome.Failed failed) {
        return switch (failed.reason()) {
            case INVALID_REQUEST -> configInvalid();
            case NOT_CONFIGURED -> new StepFailedException(CAPABILITY_UNAVAILABLE,
                    "Image generation isn't available for this model right now.");
            case CONTENT_REFUSED -> new StepFailedException(IMAGE_REFUSED,
                    "The image service declined to make this image. Change the description or the pictures, "
                            + "then run again.");
            case NO_RESULT -> responseInvalid();
            case RATE_LIMITED -> new StepFailedException(QUOTA_EXCEEDED,
                    "The image service is busy with other requests. Try again in a few minutes.");
            case VENDOR_UNAVAILABLE -> new StepFailedException(PROVIDER_UNAVAILABLE,
                    "The image service isn't answering right now. Try again in a few minutes.");
            case VENDOR_REJECTED -> new StepFailedException(REQUEST_FAILED,
                    "The image service couldn't complete this request.");
            case TIMEOUT -> new StepFailedException(PROVIDER_TIMEOUT, "The image service took too long to answer.");
        };
    }

    static StepFailedException configInvalid() {
        return new StepFailedException(IMAGE_CONFIG_INVALID,
                "The image settings of this step don't fit the chosen model. Check the step's settings.");
    }

    /** A vendor answered with nothing, or with bytes that are not an image the step accepts. */
    static StepFailedException responseInvalid() {
        return new StepFailedException(RESPONSE_INVALID, "The image service didn't return a usable image.");
    }

    static StepFailedException storeUnavailable() {
        return new StepFailedException(STORE_UNAVAILABLE, "Couldn't save the step's files");
    }

    static StepFailedException mediaDisabled() {
        return new StepFailedException(MEDIA_DISABLED, "Media engine is currently disabled");
    }

    /** The member's input is the cause; {@code message} must be a fixed sentence, never a prompt or a name. */
    static StepFailedException inputRejected(String message) {
        return new StepFailedException(INPUT_REJECTED, message);
    }
}

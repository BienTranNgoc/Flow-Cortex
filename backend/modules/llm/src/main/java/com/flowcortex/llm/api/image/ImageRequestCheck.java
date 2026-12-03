package com.flowcortex.llm.api.image;

import java.util.Optional;

/** Checks an {@link ImageRequest} against a model's {@link ImageModelFacts} before any outbound call. */
public final class ImageRequestCheck {

    private static final String AUTO_ASPECT = "auto";

    private ImageRequestCheck() {
    }

    /**
     * The name of the first parameter the model refuses, or empty when the request is acceptable. A parameter
     * the caller set that the model does not take, a value outside the model's values, a count above its
     * maximum and too many reference images are all refused. A blank string counts as not set.
     */
    public static Optional<String> check(ImageModelFacts facts, ImageRequest request) {
        if (isSet(request.aspectRatio()) && !acceptsChoice(facts.aspectRatio(), request.aspectRatio())) {
            return Optional.of("aspectRatio");
        }
        // 'auto' keeps the source image's ratio, so the vendor rejects it when there is no source image.
        if (AUTO_ASPECT.equals(request.aspectRatio()) && request.referenceImages().isEmpty()) {
            return Optional.of("aspectRatio");
        }
        if (request.count() != null && (request.count() < 1 || request.count() > facts.maxCount())) {
            return Optional.of("count");
        }
        if (isSet(request.outputFormat()) && !acceptsChoice(facts.outputFormat(), request.outputFormat())) {
            return Optional.of("outputFormat");
        }
        if (request.seed() != null && !facts.seed()) {
            return Optional.of("seed");
        }
        if (isSet(request.style()) && !acceptsChoice(facts.style(), request.style())) {
            return Optional.of("style");
        }
        if (isSet(request.magicPrompt()) && !acceptsChoice(facts.magicPrompt(), request.magicPrompt())) {
            return Optional.of("magicPrompt");
        }
        if (isSet(request.negativePrompt()) && !facts.negativePrompt()) {
            return Optional.of("negativePrompt");
        }
        if (request.imageWeight() != null && !acceptsImageWeight(facts, request)) {
            return Optional.of("imageWeight");
        }
        if (request.referenceImages().size() > facts.maxReferenceImages()) {
            return Optional.of("referenceImages");
        }
        return Optional.empty();
    }

    /** The weight steers a remix, so it needs a source image and a value in 1 to 100. */
    private static boolean acceptsImageWeight(ImageModelFacts facts, ImageRequest request) {
        return facts.imageWeight() && !request.referenceImages().isEmpty()
                && request.imageWeight() >= 1 && request.imageWeight() <= 100;
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean acceptsChoice(Optional<ImageModelFacts.Choice> choice, String value) {
        return choice.isPresent() && choice.get().values().contains(value);
    }
}

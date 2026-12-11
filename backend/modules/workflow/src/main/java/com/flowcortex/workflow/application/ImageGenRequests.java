package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.llm.api.image.ImageRequestCheck;
import java.util.List;
import java.util.Optional;

/**
 * The one builder of an {@link ImageRequest} from an {@link ImageGenConfig}, used when a workflow is saved (with
 * placeholder references, only their count matters) and when the step runs, so what saves also runs.
 */
final class ImageGenRequests {

    private ImageGenRequests() {
    }

    static ImageRequest of(ImageGenConfig config, String prompt, List<ReferenceImage> references) {
        return new ImageRequest(prompt, config.aspectRatio(), config.numImages(), config.outputFormat(), references,
                config.seed(), config.style(), config.magicPrompt(), config.negativePrompt(), config.imageWeight());
    }

    /** The name of the first request parameter {@code facts} refuses, or empty when the request is acceptable. */
    static Optional<String> refusal(ImageModelFacts facts, ImageRequest request) {
        return ImageRequestCheck.check(facts, request);
    }

    /**
     * How many images a run of this config asks for: its count, else the model's default; a model that takes no
     * count makes one. Price and the step output both read this.
     */
    static int effectiveCount(ImageGenConfig config, ImageModelFacts facts) {
        if (facts.maxCount() == 0) {
            return 1;
        }
        return config.numImages() != null ? config.numImages() : facts.defaultCount();
    }
}

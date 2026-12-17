package com.flowcortex.llm.api.image;

import java.time.Duration;
import java.util.Optional;

/** The image port: one call per generation, blocking until the images are downloaded or the call failed. */
public interface ImageGeneration {

    /**
     * Never throws for a vendor or request problem; every such case is an {@link ImageOutcome.Failed}.
     * An unknown model key, or a parameter outside the model's {@link ImageModelFacts}, fails with
     * {@link ImageOutcome.Reason#INVALID_REQUEST} before any outbound call.
     */
    ImageOutcome generate(String modelKey, ImageRequest request);

    /**
     * The provider key of the adapter that serves {@code modelKey}, whether or not that provider has its
     * settings; empty for an unknown or null key. A caller prices and routes a model by this key.
     */
    Optional<String> providerOf(String modelKey);

    /** The longest one {@link #generate} call can take: the deadline every adapter shares. */
    Duration worstCase();
}

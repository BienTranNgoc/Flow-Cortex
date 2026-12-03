package com.flowcortex.llm.api.image;

import java.util.Set;

/**
 * One vendor's implementation of the image port for the model keys it owns. The dispatcher has already checked
 * the request against {@code facts} and the provider's configuration, so an adapter only calls its vendor.
 */
public interface ImageModelAdapter {

    /** The key of the provider bean that owns this adapter's settings, for example {@code fal}. */
    String providerKey();

    /** Every model key this adapter serves; each is a key of {@link ImageModelFacts#all()}. */
    Set<String> modelKeys();

    /** Blocks until the images are downloaded or the call failed; never throws for a vendor problem. */
    ImageOutcome generate(String modelKey, ImageRequest request, ImageModelFacts facts);
}

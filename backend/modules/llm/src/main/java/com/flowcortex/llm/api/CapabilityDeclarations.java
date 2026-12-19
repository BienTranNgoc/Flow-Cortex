package com.flowcortex.llm.api;

import java.util.Collection;

/** How a module tells the catalog which capabilities (step types) its code runs. */
public interface CapabilityDeclarations {

    /** Adds the caller's capabilities to the set the catalog compares with its capability rows. */
    void declare(Collection<String> capabilities);

    /** Records the capabilities whose executor runs on the model the catalog resolves for them. */
    void declareModelRouted(Collection<String> capabilities);
}

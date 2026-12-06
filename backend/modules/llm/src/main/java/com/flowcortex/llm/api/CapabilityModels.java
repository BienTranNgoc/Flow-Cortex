package com.flowcortex.llm.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Read access to the models each capability can run now. */
public interface CapabilityModels {

    /**
     * The runnable models of each capability, sorted by model key. One statement per call and no cache, so a
     * caller sees an admin's write at once. A capability with no runnable row maps to {@code []}; an empty
     * input reads nothing and answers an empty map.
     */
    Map<String, List<ModelOption>> runnable(Collection<String> capabilities);
}

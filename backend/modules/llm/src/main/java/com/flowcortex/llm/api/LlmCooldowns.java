package com.flowcortex.llm.api;

import java.util.List;

/** Reads which models the language-model gateway is skipping now. */
public interface LlmCooldowns {

    /**
     * The models cooling now, soonest end first. Empty when none cools, when cooldowns are switched off
     * and when the store cannot be read within its bound.
     */
    List<LlmCooldown> active();
}

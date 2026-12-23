package com.flowcortex.chat.api;

import java.util.List;
import java.util.UUID;

/**
 * Read-only port exposing a member's onboarding answers and remembered chat facts to other modules.
 * Every method is owner-scoped and fails open on storage errors without logging member-derived text.
 */
public interface MemberMemory {

    /**
     * Renders the member's onboarding answers and {@code <<<FACTS>>>} fenced block without requiring a
     * chat conversation or settling member stage. Returns {@code ""} when there is nothing to say or
     * when backing stores cannot be read.
     */
    String promptBlock(UUID ownerId);

    /**
     * Returns the owner's newest remembered facts capped by {@code flowcortex.chat.memory.facts-per-turn}
     * when chat memory is enabled; returns {@link List#of()} when it is disabled, when the member switched
     * remembering off for themselves, or on read failure. {@link #promptBlock} leaves facts out in the same cases.
     */
    List<RememberedFact> facts(UUID ownerId);
}

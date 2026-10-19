package com.flowcortex.workflow.api;

import java.util.UUID;

/** The Product Video workflow, seeded by a migration under this fixed id. */
public final class ProductVideoWorkflow {

    public static final UUID ID = UUID.fromString("9aa35334-b672-4b6c-93e8-1a4c2cc14301");

    /** Shortest rendered video; shorter speech is padded to it. Mirrors
     * {@code productVideoMinDurationSeconds} in contracts/limits.json. */
    public static final int MIN_VIDEO_SECONDS = 10;

    /** Longest speech the renderer accepts; a longer one fails its step with {@code speech_too_long}.
     * Mirrors {@code productVideoMaxSpeechSeconds} in contracts/limits.json. */
    public static final int MAX_SPEECH_SECONDS = 15;

    private ProductVideoWorkflow() {
    }
}

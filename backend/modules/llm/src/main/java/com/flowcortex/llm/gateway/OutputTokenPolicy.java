package com.flowcortex.llm.gateway;

import java.util.Locale;

/**
 * The output-token ceiling of a JSON request. A cap below the ceiling truncates a structured answer
 * into an unusable one while costing the same, so callers cannot ask for one.
 */
public final class OutputTokenPolicy {

    private static final int GEMINI_CEILING = 65536;
    /** The answer shares the server's context window with the prompt, so a higher ceiling leaves less to ask with. */
    private static final int OLLAMA_CEILING = 4096;
    private static final int DEFAULT_CEILING = 16384;

    private OutputTokenPolicy() {
    }

    /**
     * 65536 for a model id starting {@code gemini}, 4096 for one starting {@code ollama/} (any case), 16384 for any
     * other.
     */
    public static int jsonCap(String model) {
        if (ModelVendor.of(model) == ModelVendor.OLLAMA) {
            return OLLAMA_CEILING;
        }
        return model != null && model.toLowerCase(Locale.ROOT).startsWith("gemini") ? GEMINI_CEILING : DEFAULT_CEILING;
    }
}

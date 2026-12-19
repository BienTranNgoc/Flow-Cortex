package com.flowcortex.llm.gateway;

import java.util.List;
import java.util.Locale;

/**
 * The provider a model id belongs to, read from the id's prefix; every id that is not Ark's or Ollama's is
 * Gemini's.
 */
public enum ModelVendor {

    GEMINI("gemini"),
    ARK("ark"),
    OLLAMA("ollama");

    private static final String OLLAMA_PREFIX = "ollama/";

    private static final List<String> ARK_PREFIXES = List.of("seed", "dola", "deepseek", "glm");

    private final String tag;

    ModelVendor(String tag) {
        this.tag = tag;
    }

    /** The lower-case vendor name that telemetry and the cooldown store carry. */
    public String tag() {
        return tag;
    }

    /**
     * {@link #OLLAMA} for an id starting {@code ollama/}; {@link #ARK} for one starting {@code seed},
     * {@code dola}, {@code deepseek} or {@code glm} (any case).
     */
    public static ModelVendor of(String model) {
        String id = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (id.startsWith(OLLAMA_PREFIX)) {
            return OLLAMA;
        }
        return ARK_PREFIXES.stream().anyMatch(id::startsWith) ? ARK : GEMINI;
    }

    /** The id as the vendor's API knows it: an Ollama id without its {@code ollama/} prefix, any other as it is. */
    public static String wireModel(String model) {
        return of(model) == OLLAMA ? model.substring(OLLAMA_PREFIX.length()) : model;
    }
}

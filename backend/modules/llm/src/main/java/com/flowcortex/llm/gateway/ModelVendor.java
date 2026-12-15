package com.flowcortex.llm.gateway;

import java.util.List;
import java.util.Locale;

/** The provider a model id belongs to, read from the id's prefix; every id that is not Ark's is Gemini's. */
public enum ModelVendor {

    GEMINI("gemini"),
    ARK("ark");

    private static final List<String> ARK_PREFIXES = List.of("seed", "dola", "deepseek", "glm");

    private final String tag;

    ModelVendor(String tag) {
        this.tag = tag;
    }

    /** The lower-case vendor name that telemetry and the cooldown store carry. */
    public String tag() {
        return tag;
    }

    /** {@link #ARK} for an id starting {@code seed}, {@code dola}, {@code deepseek} or {@code glm} (any case). */
    public static ModelVendor of(String model) {
        String id = model == null ? "" : model.toLowerCase(Locale.ROOT);
        return ARK_PREFIXES.stream().anyMatch(id::startsWith) ? ARK : GEMINI;
    }
}

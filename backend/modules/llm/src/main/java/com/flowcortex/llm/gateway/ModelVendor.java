package com.flowcortex.llm.gateway;

import java.util.List;
import java.util.Locale;

/**
 * The provider a model id belongs to, read from the id's prefix; every id that is not Ark's, Ollama's or the
 * TTS service's is Gemini's.
 */
public enum ModelVendor {

    GEMINI("gemini", true),
    ARK("ark", false),
    OLLAMA("ollama", false),
    TTS("tts", true);

    private static final String OLLAMA_PREFIX = "ollama/";

    private static final String TTS_PREFIX = "tts/";

    private static final List<String> ARK_PREFIXES = List.of("seed", "dola", "deepseek", "glm");

    private final String tag;

    private final boolean speaks;

    ModelVendor(String tag, boolean speaks) {
        this.tag = tag;
        this.speaks = speaks;
    }

    /** The lower-case vendor name that telemetry and the cooldown store carry. */
    public String tag() {
        return tag;
    }

    /** Whether the vendor can voice text: Gemini and the TTS service. */
    public boolean speaks() {
        return speaks;
    }

    /**
     * {@link #OLLAMA} for an id starting {@code ollama/}; {@link #TTS} for one starting {@code tts/};
     * {@link #ARK} for one starting {@code seed}, {@code dola}, {@code deepseek} or {@code glm} (any case).
     */
    public static ModelVendor of(String model) {
        String id = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (id.startsWith(OLLAMA_PREFIX)) {
            return OLLAMA;
        }
        if (id.startsWith(TTS_PREFIX)) {
            return TTS;
        }
        return ARK_PREFIXES.stream().anyMatch(id::startsWith) ? ARK : GEMINI;
    }

    /**
     * The id as the vendor's API knows it: an Ollama or TTS id without its {@code ollama/} or {@code tts/}
     * prefix, any other as it is.
     */
    public static String wireModel(String model) {
        return switch (of(model)) {
            case OLLAMA -> model.substring(OLLAMA_PREFIX.length());
            case TTS -> model.substring(TTS_PREFIX.length());
            default -> model;
        };
    }
}

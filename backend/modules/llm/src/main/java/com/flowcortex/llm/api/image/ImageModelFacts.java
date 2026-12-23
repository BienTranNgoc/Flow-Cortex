package com.flowcortex.llm.api.image;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * What one image model accepts: the parameters, their values and defaults, and the reference-image cap. The
 * values are Xood's per-model image parameter contract for these six keys; {@code ImageModelFactsTest} compares
 * every one to a fixture taken from that file. A parameter the model does not take is absent (empty, zero or
 * {@code false}), and the request check refuses it.
 *
 * @param maxCount           the model takes a count of 1 to this value; 0 when it takes no count
 * @param defaultCount       the count used when none is given; 0 when the model takes no count
 * @param seed               whether the model takes a seed
 * @param maxReferenceImages 0 when the model takes no reference image
 * @param negativePrompt     whether the model takes a negative prompt
 * @param imageWeight        whether the model takes an image weight (1 to 100, with a reference image)
 */
public record ImageModelFacts(String modelKey, Optional<Choice> aspectRatio, int maxCount, int defaultCount,
                              Optional<Choice> outputFormat, boolean seed, Optional<Choice> style,
                              Optional<Choice> magicPrompt, int maxReferenceImages, boolean negativePrompt,
                              boolean imageWeight) {

    /** The values a parameter takes, and the one used when none is given. */
    public record Choice(List<String> values, Optional<String> defaultValue) {

        public Choice {
            values = List.copyOf(values);
        }
    }

    private static final String IDEOGRAM_CONTRACT = "ideogram";

    private static final Set<String> IDEOGRAM_TIERS = Set.of("ideogram-v3-turbo", "ideogram-v3-default",
            "ideogram-v3-quality");

    private static final Map<String, ImageModelFacts> TABLE = Map.of(
            "nano-banana", new ImageModelFacts("nano-banana",
                    choice("1:1", "auto", "1:1", "16:9", "9:16", "4:3", "3:4", "3:2", "5:4", "4:5", "2:3", "21:9"),
                    4, 1,
                    choice("jpeg", "jpeg", "png"),
                    false, Optional.empty(), Optional.empty(), 10, false, false),
            "nano-banana-pro", new ImageModelFacts("nano-banana-pro",
                    choice("1:1", "1:1", "2:3", "3:2", "3:4", "4:3", "9:16", "16:9", "21:9"),
                    0, 0, Optional.empty(), false, Optional.empty(), Optional.empty(), 14, false, false),
            "nano-banana-2", new ImageModelFacts("nano-banana-2",
                    choice("1:1", "1:1", "1:4", "1:8", "2:3", "3:2", "3:4", "4:1", "4:3", "4:5", "5:4", "8:1",
                            "9:16", "16:9", "21:9"),
                    0, 0, Optional.empty(), false, Optional.empty(), Optional.empty(), 14, false, false),
            "nano-banana-2-lite", new ImageModelFacts("nano-banana-2-lite",
                    choice("1:1", "1:1", "2:3", "3:2", "3:4", "4:3", "4:5", "5:4", "9:16", "16:9", "21:9"),
                    0, 0, Optional.empty(), false, Optional.empty(), Optional.empty(), 14, false, false),
            "imagen-4", new ImageModelFacts("imagen-4",
                    choice("1:1", "1:1", "16:9", "9:16", "4:3", "3:4"),
                    4, 1, Optional.empty(), false, Optional.empty(), Optional.empty(), 0, false, false),
            "ideogram", new ImageModelFacts("ideogram",
                    choice("1:1", "1:1", "16:9", "9:16", "4:3", "3:4"),
                    4, 1, Optional.empty(), true,
                    Optional.of(new Choice(List.of("auto", "photoreal", "illustration", "vector", "graphic_design"),
                            Optional.empty())),
                    Optional.of(new Choice(List.of("AUTO", "ON", "OFF"), Optional.empty())), 1, true, true));

    /**
     * Models of a provider we run ourselves, outside Xood's contract: not in {@code TABLE}, so the fixture check
     * on the six Xood keys stays exact. {@code flux-schnell} takes a prompt, five aspect ratios, a count of 1 to
     * 4 and a seed; it takes no reference image.
     */
    private static final Map<String, ImageModelFacts> LOCAL_TABLE = Map.of(
            "flux-schnell", new ImageModelFacts("flux-schnell",
                    choice("1:1", "1:1", "16:9", "9:16", "4:3", "3:4"),
                    4, 1, Optional.empty(), true, Optional.empty(), Optional.empty(), 0, false, false));

    private static final Map<String, ImageModelFacts> MERGED = mergedTables();

    private static Map<String, ImageModelFacts> mergedTables() {
        Map<String, ImageModelFacts> merged = new LinkedHashMap<>(TABLE);
        merged.putAll(LOCAL_TABLE);
        return Map.copyOf(merged);
    }

    /** Every model this class covers, by model key: the six Xood contract keys and the local ones. */
    public static Map<String, ImageModelFacts> all() {
        return MERGED;
    }

    /**
     * The nine model keys a caller may name, sorted: every contract key but the bare {@code ideogram}, its tiers,
     * and the local keys.
     */
    public static SortedSet<String> modelKeys() {
        SortedSet<String> keys = new TreeSet<>(MERGED.keySet());
        keys.remove(IDEOGRAM_CONTRACT);
        keys.addAll(IDEOGRAM_TIERS);
        return keys;
    }

    /**
     * The facts of a model key as the dispatcher sees it: the three Ideogram rendering-speed keys take the
     * {@code ideogram} contract, every other contract key is its own model, and the bare {@code ideogram}
     * contract key is not a model.
     */
    public static Optional<ImageModelFacts> forModel(String modelKey) {
        if (modelKey == null || IDEOGRAM_CONTRACT.equals(modelKey)) {
            return Optional.empty();
        }
        return Optional.ofNullable(MERGED.get(IDEOGRAM_TIERS.contains(modelKey) ? IDEOGRAM_CONTRACT : modelKey));
    }

    /** {@code defaultValue} comes first so the long value list can trail. */
    private static Optional<Choice> choice(String defaultValue, String... values) {
        return Optional.of(new Choice(List.of(values), Optional.of(defaultValue)));
    }
}

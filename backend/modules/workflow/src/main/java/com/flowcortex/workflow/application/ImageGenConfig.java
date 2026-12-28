package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The config of an {@code image.gen} step: a closed object whose values the pinned model's
 * {@link ImageModelFacts} judge. {@link #parse} is the one reader, used when a workflow is saved and again when
 * the step runs. A fault reads {@code "<path>: <RULE> <detail>"} and never echoes a value.
 *
 * @param model          one of the eight image model keys
 * @param prompt         the text to draw, or {@code null} to take the step's input
 * @param referenceCount how many pictures the config wires in: {@code outputInputs} entries and, in a system-made
 *                       run, {@code runInput} names
 */
record ImageGenConfig(String model, String prompt, Integer numImages, String aspectRatio, String outputFormat,
                      Long seed, String style, String magicPrompt, String negativePrompt, Integer imageWeight,
                      int referenceCount) {

    /** Either the parsed config or the fault that refused it; exactly one is non-null. */
    record Result(ImageGenConfig config, String fault) {
    }

    static final int PROMPT_CEILING = 8000;
    static final int CAPPED_PROMPT_LENGTH = 2000;
    static final int NEGATIVE_PROMPT_LENGTH = 2000;
    static final long MAX_SEED = 2147483647L;

    private static final ObjectMapper READER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> KEYS = Set.of("model", "prompt", "numImages", "aspectRatio", "outputFormat",
            "seed", "style", "magicPrompt", "negativePrompt", "imageWeight", "outputInputs",
            RunInputShape.RUN_INPUT_KEY);
    private static final Set<String> CAPPED_PROMPT_MODELS = Set.of("nano-banana", "imagen-4", "ideogram-v3-turbo",
            "ideogram-v3-default", "ideogram-v3-quality", "flux-schnell");
    private static final int MAX_NAMED_LENGTH = 64;
    private static final ReferenceImage PLACEHOLDER = new ReferenceImage(new byte[0], "image/png");

    /** Thrown inside {@link #parse} only, to carry one fault out of a nested reader. */
    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Refused(String fault) {
            super(fault, null, false, false);
        }
    }

    static Result parse(String configJson) {
        try {
            return new Result(read(configJson), null);
        } catch (Refused refused) {
            return new Result(null, refused.getMessage());
        }
    }

    /**
     * What is wrong with {@code configJson} as a member's workflow saves it, or {@code null} when it is valid.
     * {@code runInput} is read by {@link #parse} for the runs the server makes, and refused here.
     */
    static String fault(String configJson) {
        Result result = parse(configJson);
        if (result.fault() == null && configJson != null && !configJson.isBlank()
                && rootOf(configJson).has(RunInputShape.RUN_INPUT_KEY)) {
            return RunInputShape.RUN_INPUT_KEY + ": UNKNOWN_KEY";
        }
        return result.fault();
    }

    /** The longest prompt, in characters, that {@code modelKey} takes. */
    static int promptCap(String modelKey) {
        return CAPPED_PROMPT_MODELS.contains(modelKey) ? CAPPED_PROMPT_LENGTH : PROMPT_CEILING;
    }

    /** The facts of the pinned model; the model was checked when this config was parsed. */
    ImageModelFacts facts() {
        return ImageModelFacts.forModel(model).orElseThrow();
    }

    private static ImageGenConfig read(String configJson) {
        JsonNode root = rootOf(configJson);
        unknownKeys(root);
        String model = model(root);
        ImageModelFacts facts = ImageModelFacts.forModel(model).orElseThrow();
        ImageGenConfig config = new ImageGenConfig(model, text(root, "prompt"), wholeInt(root, "numImages"),
                text(root, "aspectRatio"), text(root, "outputFormat"), seed(root), text(root, "style"),
                text(root, "magicPrompt"), text(root, "negativePrompt"), wholeInt(root, "imageWeight"),
                referenceCount(root) + RunInputShape.namedInputs(root.toString()).size());
        factsFault(config, facts);
        if (config.seed() != null && (config.seed() < 0 || config.seed() > MAX_SEED)) {
            throw new Refused("seed: OUT_OF_RANGE 0 to " + MAX_SEED);
        }
        if (config.negativePrompt() != null && length(config.negativePrompt()) > NEGATIVE_PROMPT_LENGTH) {
            throw new Refused("negativePrompt: OUT_OF_RANGE at most " + NEGATIVE_PROMPT_LENGTH + " characters");
        }
        if (config.prompt() != null && length(config.prompt()) > promptCap(model)) {
            throw new Refused("prompt: OUT_OF_RANGE at most " + promptCap(model) + " characters");
        }
        return config;
    }

    private static JsonNode rootOf(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return READER.createObjectNode();
        }
        JsonNode root;
        try {
            root = READER.readTree(configJson);
        } catch (JsonProcessingException e) {
            throw new Refused("config: WRONG_TYPE a JSON object");
        }
        if (root == null || !root.isObject()) {
            throw new Refused("config: WRONG_TYPE a JSON object");
        }
        return root;
    }

    private static void unknownKeys(JsonNode root) {
        for (String name : (Iterable<String>) root::fieldNames) {
            if ("tier".equals(name)) {
                throw new Refused("tier: NOT_TAKEN a model is named with model");
            }
            if (!KEYS.contains(name)) {
                String shown = name.length() <= MAX_NAMED_LENGTH ? name : name.substring(0, MAX_NAMED_LENGTH) + "...";
                throw new Refused(shown + ": UNKNOWN_KEY");
            }
        }
    }

    private static String model(JsonNode root) {
        JsonNode node = root.get("model");
        if (node == null || node.isNull()) {
            throw new Refused("model: REQUIRED");
        }
        if (!node.isTextual()) {
            throw new Refused("model: WRONG_TYPE text");
        }
        if (!ImageModelFacts.modelKeys().contains(node.textValue())) {
            throw new Refused("model: NOT_IN_LIST (" + String.join(", ", ImageModelFacts.modelKeys()) + ")");
        }
        return node.textValue();
    }

    private static String text(JsonNode root, String key) {
        JsonNode node = root.get(key);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new Refused(key + ": WRONG_TYPE text");
        }
        return node.textValue();
    }

    /** A whole number; one too large for an int reads as the nearest int so the range rule refuses it. */
    private static Integer wholeInt(JsonNode root, String key) {
        JsonNode node = root.get(key);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber()) {
            throw new Refused(key + ": WRONG_TYPE whole number");
        }
        return node.canConvertToInt() ? node.intValue()
                : node.bigIntegerValue().signum() > 0 ? Integer.MAX_VALUE : Integer.MIN_VALUE;
    }

    private static Long seed(JsonNode root) {
        JsonNode node = root.get("seed");
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber()) {
            throw new Refused("seed: WRONG_TYPE whole number");
        }
        return node.canConvertToLong() ? node.longValue()
                : node.bigIntegerValue().compareTo(BigInteger.ZERO) > 0 ? Long.MAX_VALUE : Long.MIN_VALUE;
    }

    private static int referenceCount(JsonNode root) {
        JsonNode node = root.get("outputInputs");
        if (node == null || node.isNull()) {
            return 0;
        }
        if (!node.isArray()) {
            throw new Refused("outputInputs: WRONG_TYPE list");
        }
        return node.size();
    }

    /** The first parameter the model's facts refuse, as a fault. */
    private static void factsFault(ImageGenConfig config, ImageModelFacts facts) {
        List<ReferenceImage> references = new ArrayList<>(Collections.nCopies(config.referenceCount(), PLACEHOLDER));
        ImageRequest request = ImageGenRequests.of(config, "", references);
        ImageGenRequests.refusal(facts, request).ifPresent(parameter -> {
            throw new Refused(describe(parameter, config, facts));
        });
    }

    private static String describe(String parameter, ImageGenConfig config, ImageModelFacts facts) {
        return switch (parameter) {
            case "aspectRatio" -> choiceFault("aspectRatio", facts.aspectRatio(), config.aspectRatio(),
                    "auto needs a reference image in outputInputs");
            case "count" -> facts.maxCount() == 0 ? "numImages: NOT_TAKEN this model makes one image"
                    : "numImages: OUT_OF_RANGE 1 to " + facts.maxCount();
            case "outputFormat" -> choiceFault("outputFormat", facts.outputFormat(), config.outputFormat(), null);
            case "style" -> choiceFault("style", facts.style(), config.style(), null);
            case "magicPrompt" -> choiceFault("magicPrompt", facts.magicPrompt(), config.magicPrompt(), null);
            case "imageWeight" -> imageWeightFault(config, facts);
            case "referenceImages" -> facts.maxReferenceImages() == 0
                    ? "outputInputs: NOT_TAKEN this model takes no reference image"
                    : "outputInputs: TOO_MANY at most " + facts.maxReferenceImages();
            default -> parameter + ": NOT_TAKEN this model does not take it";
        };
    }

    private static String choiceFault(String key, Optional<ImageModelFacts.Choice> choice, String value,
            String needsReference) {
        if (choice.isEmpty()) {
            return key + ": NOT_TAKEN this model does not take it";
        }
        if (!choice.get().values().contains(value)) {
            return key + ": NOT_IN_LIST (" + String.join(", ", choice.get().values()) + ")";
        }
        return key + ": REFERENCE_REQUIRED " + needsReference;
    }

    private static String imageWeightFault(ImageGenConfig config, ImageModelFacts facts) {
        if (!facts.imageWeight()) {
            return "imageWeight: NOT_TAKEN this model does not take it";
        }
        if (config.imageWeight() < 1 || config.imageWeight() > 100) {
            return "imageWeight: OUT_OF_RANGE 1 to 100";
        }
        return "imageWeight: REFERENCE_REQUIRED a weight needs one reference image in outputInputs";
    }

    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }
}

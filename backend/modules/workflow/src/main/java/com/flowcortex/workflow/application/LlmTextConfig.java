package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.ModelResolveRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

record LlmTextConfig(
        String prompt,
        String systemInstruction,
        String outputFormat,
        String responseSchemaJson,
        double temperature,
        int maxOutputTokens,
        String model,
        String tier) {

    record Result(LlmTextConfig config, String fault) {
    }

    record Pins(String model, String tier) {
        static final Pins NONE = new Pins(null, null);
    }

    static final String TYPE = "llm.text";
    static final int MAX_PROMPT_LENGTH = 32000;
    static final int MAX_SYSTEM_INSTRUCTION_LENGTH = 8000;
    static final double DEFAULT_TEMPERATURE = 0.7;
    static final int DEFAULT_MAX_OUTPUT_TOKENS = 1024;
    static final int MAX_OUTPUT_TOKENS = 8192;

    private static final BigDecimal MIN_TEMPERATURE = BigDecimal.ZERO;
    private static final BigDecimal MAX_TEMPERATURE = BigDecimal.valueOf(2);
    private static final BigDecimal MIN_TOKENS = BigDecimal.ONE;
    private static final BigDecimal MAX_TOKENS = BigDecimal.valueOf(MAX_OUTPUT_TOKENS);
    private static final List<String> OUTPUT_FORMATS = List.of("text", "json");
    private static final Set<String> KEYS = Set.of("prompt", "systemInstruction", "outputFormat",
            "responseSchema", "temperature", "maxOutputTokens", "model", "tier");
    private static final int MAX_KEY_ECHO = 40;
    private static final ObjectMapper READER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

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

    static String fault(String configJson) {
        return parse(configJson).fault();
    }

    static Pins readPins(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return Pins.NONE;
        }
        try {
            JsonNode root = READER.readTree(configJson);
            if (root == null || !root.isObject()) {
                return Pins.NONE;
            }
            return new Pins(extractPin(root.get("model")), extractPin(root.get("tier")));
        } catch (JsonProcessingException e) {
            return Pins.NONE;
        }
    }

    ModelResolveRequest resolveRequest(LlmTextProperties properties) {
        return new ModelResolveRequest(TYPE, model, tier, properties.defaultModel(), true);
    }

    private static LlmTextConfig read(String configJson) {
        JsonNode root = rootOf(configJson);
        if (root == null) {
            return new LlmTextConfig(null, null, "text", null, DEFAULT_TEMPERATURE, DEFAULT_MAX_OUTPUT_TOKENS,
                    null, null);
        }
        checkUnknownKeys(root);
        String prompt = textField(root, "prompt", MAX_PROMPT_LENGTH);
        String systemInstruction = textField(root, "systemInstruction", MAX_SYSTEM_INSTRUCTION_LENGTH);
        String outputFormat = outputFormat(root);
        String responseSchemaJson = responseSchema(root, outputFormat);
        double temperature = temperature(root);
        int maxOutputTokens = maxOutputTokens(root);
        String model = pinField(root, "model");
        String tier = pinField(root, "tier");
        return new LlmTextConfig(prompt, systemInstruction, outputFormat, responseSchemaJson,
                temperature, maxOutputTokens, model, tier);
    }

    private static JsonNode rootOf(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return null;
        }
        JsonNode root;
        try {
            root = READER.readTree(configJson);
        } catch (JsonProcessingException e) {
            throw new Refused("config: WRONG_TYPE (object)");
        }
        if (root == null || root.isNull()) {
            return null;
        }
        if (!root.isObject()) {
            throw new Refused("config: WRONG_TYPE (object)");
        }
        return root;
    }

    private static void checkUnknownKeys(JsonNode root) {
        for (String name : (Iterable<String>) root::fieldNames) {
            if (!KEYS.contains(name)) {
                String shown = name.length() <= MAX_KEY_ECHO ? name : name.substring(0, MAX_KEY_ECHO) + "...";
                throw new Refused(shown + ": UNKNOWN_KEY");
            }
        }
    }

    private static String textField(JsonNode root, String key, int maxLength) {
        if (!root.has(key)) {
            return null;
        }
        JsonNode node = root.get(key);
        if (!node.isTextual()) {
            throw new Refused(key + ": WRONG_TYPE (text)");
        }
        String value = node.textValue();
        if (value.codePointCount(0, value.length()) > maxLength) {
            throw new Refused(key + ": TOO_LONG (max " + maxLength + ")");
        }
        return value;
    }

    private static String outputFormat(JsonNode root) {
        if (!root.has("outputFormat")) {
            return "text";
        }
        JsonNode node = root.get("outputFormat");
        if (!node.isTextual()) {
            throw new Refused("outputFormat: WRONG_TYPE (text)");
        }
        String value = node.textValue();
        if (!OUTPUT_FORMATS.contains(value)) {
            throw new Refused("outputFormat: NOT_IN_LIST (text, json)");
        }
        return value;
    }

    private static String responseSchema(JsonNode root, String outputFormat) {
        if (!root.has("responseSchema")) {
            return null;
        }
        if (!"json".equals(outputFormat)) {
            throw new Refused("responseSchema: NOT_ALLOWED only allowed when outputFormat is json");
        }
        JsonNode node = root.get("responseSchema");
        if (!node.isObject()) {
            throw new Refused("responseSchema: WRONG_TYPE (object)");
        }
        return node.toString();
    }

    private static double temperature(JsonNode root) {
        if (!root.has("temperature")) {
            return DEFAULT_TEMPERATURE;
        }
        JsonNode node = root.get("temperature");
        if (!node.isNumber()) {
            throw new Refused("temperature: WRONG_TYPE (number)");
        }
        BigDecimal number = node.decimalValue();
        if (number.compareTo(MIN_TEMPERATURE) < 0 || number.compareTo(MAX_TEMPERATURE) > 0) {
            throw new Refused("temperature: OUT_OF_RANGE (0..2)");
        }
        return node.doubleValue();
    }

    private static int maxOutputTokens(JsonNode root) {
        if (!root.has("maxOutputTokens")) {
            return DEFAULT_MAX_OUTPUT_TOKENS;
        }
        JsonNode node = root.get("maxOutputTokens");
        if (!node.isIntegralNumber()) {
            throw new Refused("maxOutputTokens: WRONG_TYPE (integer)");
        }
        BigDecimal number = node.decimalValue();
        if (number.compareTo(MIN_TOKENS) < 0 || number.compareTo(MAX_TOKENS) > 0) {
            throw new Refused("maxOutputTokens: OUT_OF_RANGE (1.." + MAX_OUTPUT_TOKENS + ")");
        }
        return node.intValue();
    }

    private static String pinField(JsonNode root, String key) {
        if (!root.has(key)) {
            return null;
        }
        JsonNode node = root.get(key);
        if (node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new Refused(key + ": WRONG_TYPE (text)");
        }
        return extractPin(node);
    }

    private static String extractPin(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String value = node.textValue();
        return value.isBlank() ? null : value;
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/** Reads the config of a step whose params schema is closed, judged again when it runs by the rules that saved it. */
final class WorkStepConfig {

    static final String INVALID = "step_config_invalid";

    private static final ObjectMapper JSON = new ObjectMapper();

    private WorkStepConfig() {
    }

    /** @throws StepFailedException with {@link #INVALID} when the type's rule or schema refuses {@code config} */
    static JsonNode require(String type, String config) {
        String fault = StepConfigRules.fault(type, config);
        if (fault == null) {
            fault = StepConfigRules.schemaFault(type, config, StepParamSchemas::schemaOf);
        }
        if (fault != null) {
            throw new StepFailedException(INVALID, "The step's configuration is not valid: " + fault);
        }
        return parse(config);
    }

    /** The config as an object, or an empty one when it is absent or not a JSON object; the schema refuses the latter. */
    static JsonNode parse(String config) {
        try {
            JsonNode root = config == null || config.isBlank() ? null : JSON.readTree(config);
            return root != null && root.isObject() ? root : JSON.createObjectNode();
        } catch (JsonProcessingException e) {
            return JSON.createObjectNode();
        }
    }

    /** The text of {@code key}, or {@code null} when it is absent, not text or blank. */
    static String text(JsonNode config, String key) {
        String value = config.path(key).isTextual() ? config.get(key).textValue() : null;
        return value == null || value.isBlank() ? null : value;
    }

    /** The non-blank text items of list {@code key}, empty when it is absent. */
    static List<String> texts(JsonNode config, String key) {
        List<String> items = new ArrayList<>();
        config.path(key).forEach(item -> {
            if (item.isTextual() && !item.textValue().isBlank()) {
                items.add(item.textValue());
            }
        });
        return items;
    }

    /** What is wrong with list {@code key} when it must hold single lines up to {@code maxLength}, or {@code null}. */
    static String textListFault(JsonNode config, String key, int maxLength) {
        for (JsonNode item : config.path(key)) {
            if (!item.isTextual() || item.textValue().isBlank() || item.textValue().length() > maxLength
                    || item.textValue().chars().anyMatch(Character::isISOControl)) {
                return key + " must hold single-line texts of 1 to " + maxLength + " characters";
            }
        }
        return null;
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The readable text of a step's input: the {@code text} of an output that carries one, else the input itself. */
final class StepText {

    private static final ObjectMapper JSON = new ObjectMapper();

    private StepText() {
    }

    /** Never {@code null}; an absent input is the empty text. */
    static String of(String input) {
        if (input == null || "null".equals(input.strip())) {
            return "";
        }
        if (!input.stripLeading().startsWith("{")) {
            return input;
        }
        try {
            JsonNode text = JSON.readTree(input).get("text");
            return text != null && text.isTextual() ? text.textValue() : input;
        } catch (JsonProcessingException e) {
            return input;
        }
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobInput;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The stored input of a run's steps: what a run's start stores, and what a retry rebuilds from the run's bound inputs,
 * because a claim overwrites a step's stored input with the resolved one. One input keyed
 * {@code media} is a JSON object (a single upload); any other binding set is a JSON array in
 * position order (reference images).
 */
final class RunInputShape {

    /** The step config key, in system-made runs only, naming the bound inputs the step reads. */
    static final String RUN_INPUT_KEY = "runInput";
    private static final String SINGLE_UPLOAD_KEY = "media";
    private static final String SINGLE_INPUT_KEY = "image";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** One bound input a step reads: the name it was bound under and the input key the step is given. */
    record Named(String source, String inputKey) {
    }

    private RunInputShape() {}

    /**
     * The stored input of one step. In a system-made run it is the bound inputs its config's {@code runInput} names,
     * in that order, or none; in any other run it is {@code uploadInput} when the step takes the upload.
     */
    static String forStep(UUID workflowId, String config, boolean takesUpload, String uploadInput,
            List<MediaJobInput> bound) {
        if (!SystemWorkflows.isSystemMade(workflowId)) {
            return takesUpload ? uploadInput : null;
        }
        return storedInput(namedInputs(config).stream()
                .flatMap(named -> bound.stream()
                        .filter(input -> input.key().equals(named.source()))
                        .map(input -> new MediaJobInput(named.inputKey(), input.bucket(), input.objectKey())))
                .toList());
    }

    /**
     * What {@code config}'s {@code runInput} names: a single name is handed over as {@code image}; a list keeps its
     * order, each entry a name or {@code {"source", "as"}}. Empty when it names none.
     */
    static List<Named> namedInputs(String config) {
        if (config == null) {
            return List.of();
        }
        JsonNode runInput;
        try {
            runInput = MAPPER.readTree(config).path(RUN_INPUT_KEY);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The step config is not JSON", e);
        }
        if (runInput.isTextual()) {
            return List.of(new Named(runInput.textValue(), SINGLE_INPUT_KEY));
        }
        List<Named> named = new ArrayList<>();
        if (runInput.isArray()) {
            for (JsonNode entry : runInput) {
                String source = entry.isTextual() ? entry.textValue() : entry.path("source").asText(null);
                named.add(new Named(source, entry.path("as").asText(source)));
            }
        }
        return List.copyOf(named);
    }

    static String storedInput(List<MediaJobInput> bound) {
        if (bound.isEmpty()) {
            return null;
        }
        Object value = bound.size() == 1 && SINGLE_UPLOAD_KEY.equals(bound.getFirst().key()) ? bound.getFirst() : bound;
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Run inputs could not be serialized", e);
        }
    }
}

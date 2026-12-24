package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import java.util.List;
import java.util.UUID;

/**
 * The stored input of a run's steps: what a run's start stores, and what a retry rebuilds from the run's bound inputs,
 * because a claim overwrites a step's stored input with the resolved one. One input keyed
 * {@code media} is a JSON object (a single upload); any other binding set is a JSON array in
 * position order (reference images).
 */
final class RunInputShape {

    /** The step config key, in composed runs only, naming the one bound input the step reads. */
    static final String RUN_INPUT_KEY = "runInput";
    private static final String SINGLE_UPLOAD_KEY = "media";
    private static final String COMPOSED_INPUT_KEY = "image";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RunInputShape() {}

    /**
     * The stored input of one step. In a composed video run it is the bound input its config's {@code runInput} names,
     * rekeyed to {@code image}, or none; in any other run it is {@code uploadInput} when the step takes the upload.
     */
    static String forStep(UUID workflowId, String config, boolean takesUpload, String uploadInput,
            List<MediaJobInput> bound) {
        if (!ComposedVideoWorkflow.ID.equals(workflowId)) {
            return takesUpload ? uploadInput : null;
        }
        String key = runInputOf(config);
        return storedInput(bound.stream()
                .filter(input -> input.key().equals(key))
                .map(input -> new MediaJobInput(COMPOSED_INPUT_KEY, input.bucket(), input.objectKey()))
                .toList());
    }

    private static String runInputOf(String config) {
        if (config == null) {
            return null;
        }
        try {
            return MAPPER.readTree(config).path(RUN_INPUT_KEY).asText(null);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The step config is not JSON", e);
        }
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

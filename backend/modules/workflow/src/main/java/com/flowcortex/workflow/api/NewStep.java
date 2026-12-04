package com.flowcortex.workflow.api;

/**
 * A step to add to an existing workflow. {@code config}, when set, is the serialized JSON text the caller sent;
 * the service refuses anything that is not a JSON object. {@code position}, when set, is the order the new step
 * takes (1 to the current step count plus one); absent means the step goes last.
 */
public record NewStep(String name, String type, String inputRef, String config, Integer position) {

    /** A step that goes last. */
    public NewStep(String name, String type, String inputRef, String config) {
        this(name, type, inputRef, config, null);
    }
}

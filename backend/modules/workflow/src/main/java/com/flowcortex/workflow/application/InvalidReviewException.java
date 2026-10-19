package com.flowcortex.workflow.application;

import java.util.Map;

/** An approval whose reviewed content breaks what the review allows; nothing was decided. Rendered as a 400. */
public class InvalidReviewException extends RuntimeException {

    private final Map<String, String> errors;

    InvalidReviewException(Map<String, String> errors) {
        super("The reviewed content was refused");
        this.errors = Map.copyOf(errors);
    }

    /** Field path to a sentence written for the member, e.g. {@code segments[1].vi}. */
    public Map<String, String> errors() {
        return errors;
    }
}

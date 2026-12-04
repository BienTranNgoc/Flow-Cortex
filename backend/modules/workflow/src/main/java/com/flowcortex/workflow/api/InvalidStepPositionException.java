package com.flowcortex.workflow.api;

import com.flowcortex.shared.web.LocalizedMessage;

/** A new step's {@code position} outside 1 to the step count plus one: a 400 naming the {@code position} field. */
public class InvalidStepPositionException extends RuntimeException {

    private final LocalizedMessage detail;

    public InvalidStepPositionException(LocalizedMessage detail) {
        super(detail.toString());
        this.detail = detail;
    }

    /** The bundle key of the member-facing sentence. */
    public LocalizedMessage detail() {
        return detail;
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;

/** {@code fixed.text} — returns the text written in its config, whatever the step's input. */
class FixedTextStepExecutor implements StepExecutor {

    static final String TYPE = "fixed.text";
    static final int MAX_LENGTH = 32_000;

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Duration maxRuntime() {
        return FailStepExecutor.INLINE_MAX_RUNTIME;
    }

    static String fault(String config) {
        JsonNode text = WorkStepConfig.parse(config).get("text");
        return text != null && text.isTextual() && text.textValue().isBlank() ? "text must not be blank" : null;
    }

    @Override
    public String execute(StepContext context) {
        return WorkStepConfig.require(TYPE, context.config()).get("text").textValue();
    }
}

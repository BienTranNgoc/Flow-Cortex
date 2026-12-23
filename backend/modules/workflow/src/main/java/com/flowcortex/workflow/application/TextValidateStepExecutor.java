package com.flowcortex.workflow.application;

import java.time.Duration;
import java.util.List;

/** {@code text.validate} — passes its input text on unchanged when every configured check holds, else fails the step. */
class TextValidateStepExecutor implements StepExecutor {

    static final String TYPE = "text.validate";
    static final String FAILED = "text_validation_failed";
    static final String PATTERN_TOO_SLOW = "text_pattern_too_slow";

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

    @Override
    public String execute(StepContext context) {
        TextCheck check = TextCheck.from(WorkStepConfig.require(TYPE, context.config()));
        String text = StepText.of(context.input());
        List<String> problems;
        try {
            problems = check.problems(text, System::nanoTime);
        } catch (TextCheck.PatternTooSlowException e) {
            throw new StepFailedException(PATTERN_TOO_SLOW, "The pattern takes too long on this text. Simplify it.");
        }
        if (!problems.isEmpty()) {
            throw new StepFailedException(FAILED, String.join("\n", problems));
        }
        return text;
    }
}

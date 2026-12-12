package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.ModelOption;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.hibernate.validator.constraintvalidation.HibernateConstraintValidatorContext;

/**
 * The model pin of a step config: a top-level {@code model} (a runnable row of the step's type) or {@code tier}
 * (carried by a runnable row), never both. A pin is judged only when a write introduces or changes it, so a step
 * whose pinned model stopped running can still be edited in place. Faults are English, led by
 * {@code <key>: <RULE>} like the param check, and never repeat the caller's value.
 */
final class StepPins {

    private static final ObjectMapper READER = new ObjectMapper();
    private static final String MODEL = "model";
    private static final String TIER = "tier";

    private StepPins() {
    }

    /**
     * One step a write puts in the definition: its position, type, the config it had ({@code null} for a new step)
     * and the config the write sends.
     */
    record PinnedWrite(int index, String type, String storedConfig, String sentConfig) {
    }

    /** What the pin rule judges in one write: the steps with a changed pin and the runnable rows of their types. */
    @PinsRunnable
    record Check(List<PinnedWrite> writes, Map<String, List<ModelOption>> runnable) {
    }

    /**
     * Whether a write needs the model rows: the sent config holds a pin and it differs from the stored one. A config
     * that is not an object holds none; the definition rules refuse it.
     */
    static boolean judges(String storedConfig, String sentConfig) {
        JsonNode sent = object(sentConfig);
        if (sent == null || (pin(sent, MODEL) == null && pin(sent, TIER) == null)) {
            return false;
        }
        JsonNode stored = object(storedConfig);
        return stored == null
                || !Objects.equals(pin(stored, MODEL), pin(sent, MODEL))
                || !Objects.equals(pin(stored, TIER), pin(sent, TIER));
    }

    /**
     * The first reason the sent pin is refused, or {@code null} when the sent pin equals the stored one, there is
     * none, or it passes. {@code runnableRows} are the runnable models of {@code type}, an empty list when it has
     * none.
     */
    static String fault(String type, String storedConfig, String sentConfig, List<ModelOption> runnableRows) {
        if (!judges(storedConfig, sentConfig)) {
            return null;
        }
        JsonNode sent = object(sentConfig);
        JsonNode model = pin(sent, MODEL);
        JsonNode tier = pin(sent, TIER);
        if (model != null && !model.isTextual()) {
            return "model: NOT_TEXT";
        }
        if (tier != null && !tier.isTextual()) {
            return "tier: NOT_TEXT";
        }
        if (model != null && tier != null) {
            return "model, tier: BOTH_PINS (pin a model or a tier, not both)";
        }
        String key = model != null ? MODEL : TIER;
        if (runnableRows.isEmpty()) {
            return key + ": NO_RUNNABLE_MODELS";
        }
        if (model != null) {
            boolean runnable = runnableRows.stream().anyMatch(row -> row.modelKey().equals(model.textValue()));
            return runnable ? null : "model: MODEL_NOT_RUNNABLE ("
                    + runnableRows.stream().map(ModelOption::modelKey).sorted().collect(Collectors.joining(", "))
                    + ")";
        }
        TreeSet<String> offered = runnableRows.stream().map(ModelOption::tier)
                .filter(Objects::nonNull).collect(Collectors.toCollection(TreeSet::new));
        return offered.contains(tier.textValue()) ? null
                : "tier: TIER_NOT_OFFERED (" + (offered.isEmpty() ? "none" : String.join(", ", offered)) + ")";
    }

    /** The pin value of {@code key}, or {@code null} when absent or JSON null. */
    private static JsonNode pin(JsonNode object, String key) {
        JsonNode value = object.get(key);
        return value == null || value.isNull() ? null : value;
    }

    private static JsonNode object(String config) {
        if (config == null || config.isBlank()) {
            return null;
        }
        try {
            JsonNode root = READER.readTree(config);
            return root != null && root.isObject() ? root : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = CheckValidator.class)
    @interface PinsRunnable {

        String message() default "pin is not runnable";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** One violation per refused pin at {@code steps[i].config}, the path the shared 400 handler maps. */
    public static final class CheckValidator implements ConstraintValidator<PinsRunnable, Check> {

        @Override
        public boolean isValid(Check check, ConstraintValidatorContext context) {
            HibernateConstraintValidatorContext hibernateContext =
                    context.unwrap(HibernateConstraintValidatorContext.class);
            context.disableDefaultConstraintViolation();
            boolean valid = true;
            for (PinnedWrite write : check.writes()) {
                String fault = fault(write.type(), write.storedConfig(), write.sentConfig(),
                        check.runnable().getOrDefault(write.type(), List.of()));
                if (fault != null) {
                    valid = false;
                    // A message parameter is inserted literally, so the fault text is never interpolated.
                    hibernateContext.addMessageParameter("fault", fault)
                            .buildConstraintViolationWithTemplate("{fault}")
                            .addPropertyNode("steps")
                            .addPropertyNode("config").inIterable().atIndex(write.index())
                            .addConstraintViolation();
                }
            }
            return valid;
        }
    }
}

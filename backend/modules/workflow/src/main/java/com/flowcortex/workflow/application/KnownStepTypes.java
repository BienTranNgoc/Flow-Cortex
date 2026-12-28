package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.NewWorkflowStep;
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
import java.util.Set;
import java.util.TreeSet;
import org.hibernate.validator.constraintvalidation.HibernateConstraintValidatorContext;

/**
 * Every step of a new workflow names a type the engine can run; one of {@link StepTypesView#NEVER_SAVED} is refused as
 * if the engine did not know it. A type that consumes assets
 * snapshotted at run start is valid only when the workflow starts with that input model, or when
 * it reads the file of an earlier remote or ingest step through {@code outputInputs} (and after an
 * ingest step it must); provider-backed remote steps resolve ordinary run/prior-step data and do not share this rule.
 * Violations are reported per step as {@code steps[i].type}, the path the shared 400 handler
 * puts under {@code errors}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = KnownStepTypes.Validator.class)
@interface KnownStepTypes {

    String message() default "unknown step type";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /**
     * The steps being created, with the types the registry knows, those of them that take the
     * assets stored at run start, those of them that run remotely, those that copy an upload
     * into their own output, those an iterate step may run per item, and the files each type
     * declares it records ({@link StepFileOutputs}), the inline types that read earlier steps' files
     * through {@code outputInputs} ({@link StepExecutor#readsOutputInputs()}), and the capability types the catalog
     * has switched off, each with the refusal text already resolved at the request's locale.
     */
    @KnownStepTypes
    record Definition(List<NewWorkflowStep> steps, Set<String> knownTypes, Set<String> storedInputTypes,
            Set<String> remoteTypes, Set<String> ingestTypes, Set<String> iterateChildTypes,
            Map<String, Set<String>> declaredOutputs, Set<String> outputInputTypes, Map<String, String> switchedOff) {
    }

    final class Validator implements ConstraintValidator<KnownStepTypes, Definition> {

        private static final ObjectMapper CONFIG_READER = new ObjectMapper();
        private static final String INSTRUCTION = "instruction";
        private static final int MAX_INSTRUCTION_CHARACTERS = 2000;
        private static final String INGEST_REFUSAL =
                "'{type}' follows an ingest step, so it must read the file through outputInputs";
        private static final String FILE_REFUSAL =
                "'{type}' needs a file from an earlier step, so it must read it through outputInputs";
        /**
         * The video operations: their handlers read a file by input key ({@code video}, {@code image},
         * {@code clip_N}), never the run upload's {@code media}, so each takes its file from an earlier step.
         */
        static final Set<String> FILE_READING_TYPES = Set.of("inspect", "contact_sheet", "detect_shots",
                "still", "flip", "reframe", "derive", "grade_match", "concat_video", "caption_burn", "clean_overlay",
                "timeline_audio");

        @Override
        public boolean isValid(Definition definition, ConstraintValidatorContext context) {
            boolean valid = true;
            // The caller's type goes in as a message parameter, which is inserted literally rather
            // than interpolated; the template itself holds only the registry's own type names.
            Set<String> allowedTypes = new TreeSet<>(definition.knownTypes());
            allowedTypes.addAll(HumanSteps.TYPES);
            allowedTypes.removeAll(StepTypesView.NEVER_SAVED);
            String template = "unknown capability '{type}'; allowed: " + String.join(", ", allowedTypes);
            HibernateConstraintValidatorContext hibernateContext =
                    context.unwrap(HibernateConstraintValidatorContext.class);
            context.disableDefaultConstraintViolation();

            List<NewWorkflowStep> steps = definition.steps();

            boolean startsWithStoredInput = !steps.isEmpty()
                    && definition.storedInputTypes().contains(steps.get(0).type());
            boolean startsWithIngest = !steps.isEmpty() && definition.ingestTypes().contains(steps.get(0).type());

            for (int i = 0; i < steps.size(); i++) {
                String type = steps.get(i).type();
                if (!allowedTypes.contains(type)) {
                    valid = false;
                    violation(hibernateContext, template, type, i);
                } else if (switchedOffText(steps.get(i), definition.switchedOff()) != null) {
                    valid = false;
                    // A message parameter is inserted literally: `{`, `}` and `$` in the text are never interpolated.
                    hibernateContext.addMessageParameter("reason",
                                    switchedOffText(steps.get(i), definition.switchedOff()))
                            .buildConstraintViolationWithTemplate("{reason}")
                            .addPropertyNode("steps")
                            .addPropertyNode("type").inIterable().atIndex(i)
                            .addConstraintViolation();
                } else if (FILE_READING_TYPES.contains(type)) {
                    if (!readsOnlyFileSteps(steps, i, definition)) {
                        valid = false;
                        violation(hibernateContext, startsWithIngest ? INGEST_REFUSAL : FILE_REFUSAL, type, i);
                    }
                } else if (i > 0 && definition.storedInputTypes().contains(type)) {
                    boolean readsEarlierFiles = readsOnlyFileSteps(steps, i, definition);
                    String refusal = null;
                    if (startsWithIngest) {
                        if (!readsEarlierFiles) {
                            refusal = INGEST_REFUSAL;
                        }
                    } else if (!startsWithStoredInput && !readsEarlierFiles) {
                        refusal = "'{type}' needs an uploaded file, so the workflow must start with a media step";
                    }
                    if (refusal != null) {
                        valid = false;
                        violation(hibernateContext, refusal, type, i);
                    }
                }
                boolean runsInline = allowedTypes.contains(type) && !definition.remoteTypes().contains(type);
                String configFault = configFault(steps, i, runsInline, definition);
                if (configFault != null) {
                    valid = false;
                    // A message parameter is inserted literally, so the caller's text is never interpolated.
                    hibernateContext.addMessageParameter("fault", configFault)
                            .buildConstraintViolationWithTemplate("{fault}")
                            .addPropertyNode("steps")
                            .addPropertyNode("config").inIterable().atIndex(i)
                            .addConstraintViolation();
                }
            }
            return valid;
        }

        /** The refusal text of the first switched-off type the step runs (an iterate step also runs its child), or null. */
        private static String switchedOffText(NewWorkflowStep step, Map<String, String> switchedOff) {
            if (switchedOff.isEmpty()) {
                return null;
            }
            return IterateStepConfig.effectiveTypes(step.type(), step.config()).stream()
                    .map(switchedOff::get)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        }

        /**
         * Whether step {@code index} declares {@code outputInputs} and every step it names is an earlier remote
         * or ingest step: those record the file the step reads, an inline text step does not.
         */
        private static boolean readsOnlyFileSteps(List<NewWorkflowStep> steps, int index, Definition definition) {
            List<Integer> sources = StoredWithOutputsResolver.declaredSourceOrders(steps.get(index).config());
            return !sources.isEmpty() && sources.stream().allMatch(order -> order >= 1 && order <= index
                    && isFileSource(steps.get(order - 1).type(), definition));
        }

        private static boolean isFileSource(String type, Definition definition) {
            return definition.remoteTypes().contains(type) || definition.ingestTypes().contains(type);
        }

        /**
         * What is wrong with the config of step {@code steps[index]}: its {@code outputInputs} declaration, the files
         * those entries take from earlier steps, then its type's rule, then an iterate step's child type, then its
         * type's params schema; or {@code null}.
         */
        private static String configFault(List<NewWorkflowStep> steps, int index, boolean runsInline,
                Definition definition) {
            NewWorkflowStep step = steps.get(index);
            String fault = StoredWithOutputsResolver.declarationFault(step.config(), index + 1);
            if (fault == null && runsInline && !definition.outputInputTypes().contains(step.type())
                    && StoredWithOutputsResolver.declaresOutputInputs(step.config())) {
                return "only a remote step reads outputInputs; '" + step.type() + "' runs inline";
            }
            if (fault == null) {
                fault = undeclaredFileFault(step.config(), steps, definition);
            }
            if (fault != null) {
                return fault;
            }
            if (HumanSteps.QA_REVIEW.equals(step.type())) {
                fault = qaReviewFault(step.config());
            } else {
                fault = StepConfigRules.fault(step.type(), step.config());
                if (fault == null) {
                    fault = iterateChildFault(step, definition.iterateChildTypes());
                }
            }
            return fault != null ? fault
                    : StepConfigRules.schemaFault(step.type(), step.config(), StepParamSchemas::schemaOf);
        }

        /** The child type is not echoed: it is the caller's text. */
        private static String iterateChildFault(NewWorkflowStep step, Set<String> iterateChildTypes) {
            if (!IterateStepConfig.TYPE.equals(step.type())
                    || iterateChildTypes.contains(IterateStepConfig.parse(step.config()).childType())) {
                return null;
            }
            return "child.type is not allowed; allowed: " + String.join(", ", new TreeSet<>(iterateChildTypes));
        }

        /**
         * What is wrong with a {@code qa.review} config, or {@code null}. Runs after
         * {@link StoredWithOutputsResolver#declarationFault}, so the config is absent or a JSON object here.
         */
        static String qaReviewFault(String config) {
            if (config == null || config.isBlank()) {
                return null;
            }
            JsonNode root;
            try {
                root = CONFIG_READER.readTree(config);
            } catch (JsonProcessingException e) {
                return "config is not JSON";
            }
            for (String key : (Iterable<String>) root::fieldNames) {
                if (!INSTRUCTION.equals(key)) {
                    return "qa.review config takes only an instruction; found '" + key + "'";
                }
            }
            JsonNode instruction = root.get(INSTRUCTION);
            if (instruction == null) {
                return null;
            }
            if (!instruction.isTextual()) {
                return "qa.review instruction must be text";
            }
            String text = instruction.textValue();
            if (text.codePointCount(0, text.length()) > MAX_INSTRUCTION_CHARACTERS) {
                return "qa.review instruction is over " + MAX_INSTRUCTION_CHARACTERS + " characters";
            }
            return null;
        }

        /** The first {@code outputInputs} entry naming a file its source step's type declares it does not record. */
        private static String undeclaredFileFault(String config, List<NewWorkflowStep> steps, Definition definition) {
            return StepFileOutputs.firstUndeclared(config, order -> order <= steps.size()
                            ? definition.declaredOutputs().get(steps.get(order - 1).type())
                            : null)
                    .map(undeclared -> "outputInputs reads '" + undeclared.file() + "' from step "
                            + undeclared.sourceOrder() + ", which records "
                            + (undeclared.recorded().isEmpty()
                                    ? "no files"
                                    : "only: " + String.join(", ", new TreeSet<>(undeclared.recorded()))))
                    .orElse(null);
        }

        private static void violation(HibernateConstraintValidatorContext context, String template, String type,
                int index) {
            context.addMessageParameter("type", type)
                    .buildConstraintViolationWithTemplate(template)
                    .addPropertyNode("steps")
                    .addPropertyNode("type").inIterable().atIndex(index)
                    .addConstraintViolation();
        }
    }
}

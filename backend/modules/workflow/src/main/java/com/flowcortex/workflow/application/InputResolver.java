package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.domain.WorkflowRun;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Input resolution: step 1 resolves to the run's own input; step N defaults to the preceding
 * step's output. {@code {step:K}} returns a prior step's complete output, while
 * {@code {step:K.field}} reads one field from that output. Any unresolved reference (bad
 * format, unknown/forward step, missing output, non-JSON, missing field) throws rather than
 * returning empty, so the orchestrator turns it into a run error.
 *
 * <p>Builds its own plain {@link ObjectMapper} rather than injecting Spring Boot's
 * auto-configured one: parsing a step output needs none of that bean's customization, and Boot
 * 4.1 doesn't guarantee a consumer classpath alone registers it.
 */
@Component
class InputResolver {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DataStoreReads dataStore;

    @Autowired
    InputResolver(DataStoreReads dataStore) {
        this.dataStore = dataStore;
    }

    /** Without a data store: only references to steps resolve. */
    InputResolver() {
        this(null);
    }

    /**
     * What a step of {@code run} reads, whichever of the three references {@code inputRef} is. The text found is
     * returned as it is: a reference written inside an answer, an entry or an output is never read in turn.
     */
    String resolveFor(WorkflowRun run, int stepOrder, String inputRef, Map<Integer, String> priorOutputs) {
        Optional<String> key = dataStore == null ? Optional.empty() : DataStoreReferences.keyOf(inputRef);
        return key.isPresent() ? dataStore.read(run.getId(), key.get())
                : resolve(stepOrder, inputRef, run.getInput(), InputAnswers.readValues(run.getInputValues()),
                        priorOutputs);
    }

    /**
     * @param stepOrder   1-based position of the step being resolved
     * @param inputRef     raw {@code input_ref}, or {@code null}/blank for the default (previous output)
     * @param runInput     the run's own input (used for step 1 only)
     * @param priorOutputs step_order -> output, for steps already completed in this run
     */
    String resolve(int stepOrder, String inputRef, String runInput, Map<Integer, String> priorOutputs) {
        return resolve(stepOrder, inputRef, runInput, null, priorOutputs);
    }

    /**
     * The same for a run started with an input form: {@code {input:key}} reads one answer, on the first step too, and
     * a field left empty reads as empty text.
     * @param formValues the run's answers by field key, or {@code null} for a run without a form
     */
    String resolve(int stepOrder, String inputRef, String runInput, Map<String, String> formValues,
            Map<Integer, String> priorOutputs) {
        Optional<String> key = StepReferences.inputKey(inputRef);
        if (key.isPresent()) {
            if (formValues == null) {
                throw new IllegalStateException("input_ref " + inputRef + " needs a run started with an input form");
            }
            return formValues.getOrDefault(key.get(), "");
        }
        if (stepOrder == 1) {
            return runInput;
        }
        if (inputRef != null && !inputRef.isBlank()) {
            return resolveRef(inputRef, priorOutputs);
        }
        int previousOrder = stepOrder - 1;
        // A null VALUE for an already-completed step is real data (e.g. an "echo" step given a
        // null input), not absence — containsKey is the only check that distinguishes that from
        // the real error case: step (stepOrder - 1) never completed at all.
        if (!priorOutputs.containsKey(previousOrder)) {
            throw new IllegalStateException("Step " + previousOrder + " produced no output to default from");
        }
        return priorOutputs.get(previousOrder);
    }

    private String resolveRef(String inputRef, Map<Integer, String> priorOutputs) {
        // A by-name head is canonicalized to an order when the run starts, so one here is malformed.
        StepReferences.Reference reference = StepReferences.parse(inputRef)
                .filter(parsed -> parsed.head() instanceof StepReferences.Order)
                .orElseThrow(() -> new IllegalStateException("Invalid input_ref format: " + inputRef));
        int referencedOrder = ((StepReferences.Order) reference.head()).value();
        String referencedOutput = priorOutputs.get(referencedOrder);
        if (referencedOutput == null) {
            throw new IllegalStateException(
                    "input_ref " + inputRef + " references step " + referencedOrder + " with no output available");
        }
        if (reference.path().isEmpty()) {
            return referencedOutput;
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(referencedOutput);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "input_ref " + inputRef + " target step " + referencedOrder + " output is not valid JSON", e);
        }
        JsonNode value = node;
        for (StepReferences.Segment segment : reference.path()) {
            JsonNode next = switch (segment) {
                case StepReferences.Field field -> value.get(field.name());
                case StepReferences.Index index -> value.get(index.position());
            };
            if (next == null || next.isNull()) {
                throw new IllegalStateException("input_ref " + inputRef + " " + describe(segment)
                        + " not found in step " + referencedOrder + " output");
            }
            value = next;
        }
        return value.isTextual() ? value.asText() : value.toString();
    }

    private static String describe(StepReferences.Segment segment) {
        return switch (segment) {
            case StepReferences.Field field -> "field '" + field.name() + "'";
            case StepReferences.Index index -> "index [" + index.position() + "]";
        };
    }
}

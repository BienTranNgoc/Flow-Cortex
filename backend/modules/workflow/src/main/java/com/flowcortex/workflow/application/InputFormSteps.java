package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Whether a workflow's input form and its steps fit: every {@code {input:key}} names a field that holds text, and
 * the form asks for a file exactly when the first step works on one.
 */
final class InputFormSteps {

    /** The one first step that works on several files. */
    private static final String TAKES_SEVERAL_FILES = "ingest_image";

    private InputFormSteps() {
    }

    /** One reason per step that does not fit, by step order; {@code takesUpload} is asked for a step type. */
    static Map<Integer, LocalizedMessage> faults(List<InputField> fields, List<StepDef> steps,
            Predicate<String> takesUpload) {
        Map<Integer, LocalizedMessage> faults = new TreeMap<>();
        for (StepDef step : steps) {
            referenceFault(fields, step.inputRef()).ifPresent(reason -> faults.put(step.order(), reason));
        }
        if (!fields.isEmpty() && !steps.isEmpty()) {
            StepDef first = steps.getFirst();
            fileFault(fields, first.type(), takesUpload)
                    .ifPresent(reason -> faults.putIfAbsent(first.order(), reason));
        }
        return faults;
    }

    /** @throws UnprocessableEntityException {@link WorkflowReadinessGuard#CODE}, naming every step that does not fit */
    static void check(List<InputField> fields, List<StepDef> steps, Predicate<String> takesUpload) {
        Map<Integer, LocalizedMessage> faults = faults(fields, steps, takesUpload);
        if (faults.isEmpty()) {
            return;
        }
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        faults.forEach((order, reason) -> errors.put("step" + order, reason));
        throw new UnprocessableEntityException(
                new LocalizedMessage("workflow.incomplete", faults.keySet().iterator().next()),
                WorkflowReadinessGuard.CODE, errors);
    }

    /** Why the form cannot answer {@code inputRef}; empty when it can, or when the step reads no field. */
    static Optional<LocalizedMessage> referenceFault(List<InputField> fields, String inputRef) {
        return StepReferences.inputKey(inputRef).flatMap(key -> {
            Optional<InputField> field = fields.stream().filter(candidate -> candidate.key().equals(key)).findFirst();
            if (field.isEmpty()) {
                return Optional.of(new LocalizedMessage("workflow.reference.unknownField", key));
            }
            return field.get().takesFile()
                    ? Optional.of(new LocalizedMessage("workflow.reference.fileField", field.get().label()))
                    : Optional.empty();
        });
    }

    private static Optional<LocalizedMessage> fileFault(List<InputField> fields, String firstType,
            Predicate<String> takesUpload) {
        List<InputField> files = fields.stream().filter(InputField::takesFile).toList();
        if (!takesUpload.test(firstType)) {
            return files.isEmpty() ? Optional.empty()
                    : Optional.of(new LocalizedMessage("workflow.form.fileNotTaken"));
        }
        if (files.stream().noneMatch(InputField::required)) {
            return Optional.of(new LocalizedMessage("workflow.form.fileNeeded"));
        }
        return files.size() > 1 && !TAKES_SEVERAL_FILES.equals(firstType)
                ? Optional.of(new LocalizedMessage("workflow.form.oneFileOnly"))
                : Optional.empty();
    }
}

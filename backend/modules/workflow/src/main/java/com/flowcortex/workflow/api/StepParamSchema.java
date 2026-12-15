package com.flowcortex.workflow.api;

import java.util.List;
import java.util.Set;

/**
 * The settings a step type's config takes. An undeclared schema lists nothing and checks nothing; a declared one is
 * open (keys it does not list are allowed) or closed (they are refused). The top-level keys {@code model} and
 * {@code tier} are the step's pin, owned by the pin rule, and can never be declared here.
 */
public record StepParamSchema(boolean declared, boolean closed, List<ParamField> fields) {

    /** The keys of a step's model pin: skipped by the param check and never a schema field. */
    public static final Set<String> PIN_KEYS = Set.of("model", "tier");

    private static final StepParamSchema UNDECLARED = new StepParamSchema(false, false, List.of());

    /** @throws IllegalArgumentException when the schema declares a pin key or a key twice, or an undeclared one lists fields */
    public StepParamSchema {
        fields = fields == null ? List.of() : List.copyOf(fields);
        if (!declared && (closed || !fields.isEmpty())) {
            throw new IllegalArgumentException("an undeclared schema lists no fields and is not closed");
        }
        for (ParamField field : fields) {
            if (PIN_KEYS.contains(field.key())) {
                throw new IllegalArgumentException("a schema must not declare the pin key '" + field.key() + "'");
            }
        }
        ParamField.requireDistinct("schema", fields.stream().map(ParamField::key).toList());
    }

    public static StepParamSchema undeclared() {
        return UNDECLARED;
    }

    /** A declared schema that refuses keys it does not list. */
    public static StepParamSchema closed(ParamField... fields) {
        return new StepParamSchema(true, true, List.of(fields));
    }

    /** A declared schema that allows keys it does not list. */
    public static StepParamSchema open(ParamField... fields) {
        return new StepParamSchema(true, false, List.of(fields));
    }
}

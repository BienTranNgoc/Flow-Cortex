package com.flowcortex.workflow.application;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code {data:KEY}} form of a step's {@code input_ref}: the whole value of one entry of the workflow's data
 * store. A key may hold dots, so no path follows it.
 */
final class DataStoreReferences {

    private static final Pattern REFERENCE = Pattern.compile("\\{data:([^{}]+)}");

    private DataStoreReferences() {
    }

    /** The key {@code inputRef} reads; empty when it is another kind of reference or no key the store could hold. */
    static Optional<String> keyOf(String inputRef) {
        if (inputRef == null) {
            return Optional.empty();
        }
        Matcher matcher = REFERENCE.matcher(inputRef);
        return matcher.matches() && DataStoreRules.validKey(matcher.group(1)) ? Optional.of(matcher.group(1))
                : Optional.empty();
    }

    /**
     * The key each step reads that is neither in {@code storedKeys} nor written by an earlier step, by step order.
     * {@code steps} is in step order.
     */
    static Map<Integer, String> unknownKeys(List<StepDefinition> steps, Set<String> storedKeys) {
        Set<String> known = new HashSet<>(storedKeys);
        Map<Integer, String> unknown = new LinkedHashMap<>();
        for (StepDefinition step : steps) {
            keyOf(step.inputRef()).filter(key -> !known.contains(key))
                    .ifPresent(key -> unknown.put(step.stepOrder(), key));
            writtenKey(step.type(), step.config()).ifPresent(known::add);
        }
        return unknown;
    }

    /** The key a step of this type writes to the store, empty for a type that writes none. */
    static Optional<String> writtenKey(String type, String config) {
        return DataStoreSetStepExecutor.TYPE.equals(type) || SaveTemplateStepExecutor.TYPE.equals(type)
                ? Optional.ofNullable(WorkStepConfig.text(WorkStepConfig.parse(config), "key"))
                : Optional.empty();
    }
}

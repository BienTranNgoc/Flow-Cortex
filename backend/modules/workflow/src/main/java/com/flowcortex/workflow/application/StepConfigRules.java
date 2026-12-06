package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.IterateStepConfig;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Per-type config rules checked when a workflow is saved: a step type with an entry has its config
 * judged by that rule, a type without one is unconstrained.
 */
final class StepConfigRules {

    private static final Map<String, Function<String, String>> RULES = rules();

    private StepConfigRules() {
    }

    /** The fault the rule for {@code type} finds in {@code config}, or {@code null}. */
    static String fault(String type, String config) {
        Function<String, String> rule = type == null ? null : RULES.get(type);
        return rule == null ? null : rule.apply(config);
    }

    private static Map<String, Function<String, String>> rules() {
        Map<String, Function<String, String>> rules = new LinkedHashMap<>();
        rules.put("workflow.call", WorkflowCallConfig::fault);
        rules.put("connector.call", ConnectorCallConfig::fault);
        rules.put("drive.read", DriveReadConfig::fault);
        rules.put(IterateStepConfig.TYPE, IterateStepConfig::fault);
        rules.put(FetchVideoConfig.TYPE, FetchVideoConfig::fault);
        rules.put(ImageGenStepExecutor.TYPE, ImageGenConfig::fault);
        return Collections.unmodifiableMap(rules);
    }
}

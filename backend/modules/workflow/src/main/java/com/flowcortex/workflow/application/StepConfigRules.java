package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Per-type config rules checked when a workflow is saved: a step type with an entry has its config
 * judged by that rule, a type without one is unconstrained.
 */
final class StepConfigRules {

    private static final ObjectMapper CONFIG_READER = new ObjectMapper();
    private static final Map<String, Function<String, String>> RULES = rules();

    private StepConfigRules() {
    }

    /** The fault the rule for {@code type} finds in {@code config}, or {@code null}. */
    static String fault(String type, String config) {
        Function<String, String> rule = type == null ? null : RULES.get(type);
        return rule == null ? null : rule.apply(config);
    }

    /**
     * The first violation of {@code type}'s params schema in {@code config} as {@code "<path>: <RULE> <detail>"}, or
     * {@code null}: for an undeclared schema, a {@code null} type, or a config that passes. A blank config is an empty
     * object; a config that is not JSON is a {@code WRONG_TYPE}. Runs after the type's own rule has passed.
     */
    static String schemaFault(String type, String config, Function<String, StepParamSchema> lookup) {
        StepParamSchema schema = type == null ? null : lookup.apply(type);
        if (schema == null || !schema.declared()) {
            return null;
        }
        JsonNode root;
        try {
            root = config == null || config.isBlank() ? null : CONFIG_READER.readTree(config);
        } catch (JsonProcessingException e) {
            return "config: WRONG_TYPE (object)";
        }
        return ParamContract.violations(schema, root).stream().findFirst().orElse(null);
    }

    private static Map<String, Function<String, String>> rules() {
        Map<String, Function<String, String>> rules = new LinkedHashMap<>();
        rules.put("workflow.call", WorkflowCallConfig::fault);
        rules.put("connector.call", ConnectorCallConfig::fault);
        rules.put("drive.read", DriveReadConfig::fault);
        rules.put(IterateStepConfig.TYPE, IterateStepConfig::fault);
        rules.put(FetchVideoConfig.TYPE, FetchVideoConfig::fault);
        rules.put(ImageGenStepExecutor.TYPE, ImageGenConfig::fault);
        rules.put(LlmTextStepExecutor.TYPE, LlmTextConfig::fault);
        rules.put(FixedTextStepExecutor.TYPE, FixedTextStepExecutor::fault);
        rules.put(TextValidateStepExecutor.TYPE, TextCheck::fault);
        rules.put(SaveTemplateStepExecutor.TYPE, SaveTemplateStepExecutor::fault);
        rules.put(DataStoreSetStepExecutor.TYPE, SaveTemplateStepExecutor::fault);
        rules.put(TableStepExecutor.COMPUTE, TableStepConfig::computeFault);
        rules.put(TableStepExecutor.CHART, TableStepConfig::chartFault);
        return Collections.unmodifiableMap(rules);
    }
}

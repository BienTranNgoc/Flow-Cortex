package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.IterateStepConfig;

/**
 * What a step edit may not change: the type of a stored step, and the child type of an {@code iterate} step. Pure;
 * the caller turns a {@link Kind} into the 422.
 */
final class CapabilityLock {

    /** What was changed. */
    enum Kind {
        TYPE, CHILD
    }

    private static final ObjectMapper READER = new ObjectMapper();

    private CapabilityLock() {
    }

    /**
     * The lock an edit trips, or {@code null}. {@code sentType} and {@code sentConfig} are {@code null} when the edit
     * leaves them alone. A sent iterate config without a text {@code child.type} is left to the iterate rule, so the
     * lock never masks a malformed config.
     */
    static Kind violation(String storedType, String sentType, String storedConfig, String sentConfig) {
        if (sentType != null && !sentType.equals(storedType)) {
            return Kind.TYPE;
        }
        if (!IterateStepConfig.TYPE.equals(storedType)) {
            return null;
        }
        String stored = childType(storedConfig);
        String sent = childType(sentConfig);
        return stored != null && sent != null && !stored.equals(sent) ? Kind.CHILD : null;
    }

    /** The text {@code child.type} of an iterate config, or {@code null} when absent, not text or not JSON. */
    static String childType(String config) {
        if (config == null || config.isBlank()) {
            return null;
        }
        try {
            JsonNode type = READER.readTree(config).path("child").path("type");
            return type.isTextual() ? type.textValue() : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}

package com.flowcortex.llm.api;

import java.util.Objects;

/**
 * Parameters for resolving a capability against {@link ModelCatalog} with optional model or tier pins
 * and an unpinned default-selection policy. Blank or whitespace-only pin and default strings normalize
 * to {@code null}; when both {@code modelPin} and {@code tierPin} are present, {@code modelPin} wins.
 */
public record ModelResolveRequest(
        String capability,
        String modelPin,
        String tierPin,
        String defaultModelKey,
        boolean fallbackToStandardTier) {

    public ModelResolveRequest {
        Objects.requireNonNull(capability, "capability must not be null");
        modelPin = normalize(modelPin);
        tierPin = normalize(tierPin);
        defaultModelKey = normalize(defaultModelKey);
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}

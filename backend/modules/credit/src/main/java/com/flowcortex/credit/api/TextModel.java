package com.flowcortex.credit.api;

/** A text model as the rate card keys it: the provider that serves it and the model's registry id. */
public record TextModel(String providerKey, String modelKey) {

    public TextModel {
        if (providerKey == null || providerKey.isBlank()) {
            throw new IllegalArgumentException("providerKey must not be blank");
        }
        if (modelKey == null || modelKey.isBlank()) {
            throw new IllegalArgumentException("modelKey must not be blank");
        }
    }
}

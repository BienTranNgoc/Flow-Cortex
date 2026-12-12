package com.flowcortex.llm.api;

/**
 * Whether the registered provider behind a catalog model row can run the row, checked in this order and read
 * live at each resolution, never stored.
 */
public enum AdapterStatus {

    /** No provider is registered under the row's provider key. */
    PROVIDER_NOT_REGISTERED,

    /** The provider is registered but its settings are incomplete. */
    PROVIDER_NOT_CONFIGURED,

    /** The provider is configured but does not accept the row's model key. */
    MODEL_NOT_ACCEPTED,

    /** The provider is configured and accepts the model key. */
    READY
}

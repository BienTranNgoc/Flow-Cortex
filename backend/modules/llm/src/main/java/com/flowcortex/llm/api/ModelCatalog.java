package com.flowcortex.llm.api;

/**
 * What another module asks the catalog at run time. Both reads use only the in-memory snapshot (and, for a
 * resolve, the live readiness of the provider behind each row) and never query the database.
 */
public interface ModelCatalog {

    /**
     * Picks the model row that serves {@code capability}. A null {@code pin} lets the catalog choose when
     * exactly one row can run; a pin is honoured or refused, never replaced by another row.
     */
    ModelResolution resolve(String capability, String pin);

    /**
     * Picks the model row for {@code request}, honouring explicit model pin, tier pin, or caller-configured
     * unpinned default policy.
     */
    default ModelResolution resolve(ModelResolveRequest request) {
        return resolve(request.capability(), request.modelPin());
    }

    /** Whether the capability is on, off, not in the catalog, or the catalog has not loaded. */
    CapabilityState capabilityState(String capability);
}

package com.flowcortex.llm.api;

import java.util.List;

/** The outcome of resolving a capability, and optionally a pinned model key, against the catalog. */
public sealed interface ModelResolution {

    String capability();

    /** The one model row that serves the capability. */
    record Resolved(String capability, String modelKey, String providerKey, String mode) implements ModelResolution {
    }

    /** The capability is on and has no model rows: it takes no model. */
    record ModelLess(String capability) implements ModelResolution {
    }

    /**
     * No model can be chosen. {@code runnableModelKeys} lists the model keys that could run, ascending; it is
     * empty when the capability is unknown, off, or the catalog is not loaded.
     */
    record Refused(Code code, String capability, List<String> runnableModelKeys) implements ModelResolution {

        public Refused {
            runnableModelKeys = List.copyOf(runnableModelKeys);
        }
    }

    /** Why a resolution was refused. */
    enum Code {
        CATALOG_UNAVAILABLE,
        UNKNOWN_CAPABILITY,
        CAPABILITY_DISABLED,
        NO_MODEL,
        AMBIGUOUS,
        UNKNOWN_MODEL,
        NOT_IMPLEMENTED,
        PROVIDER_UNAVAILABLE,
        DISABLED_MODEL,
        NO_MODEL_IN_TIER
    }
}

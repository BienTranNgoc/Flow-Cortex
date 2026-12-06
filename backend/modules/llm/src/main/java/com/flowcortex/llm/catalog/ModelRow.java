package com.flowcortex.llm.catalog;

/** An immutable copy of one model row as the resolver reads it. */
record ModelRow(String capability, String modelKey, String providerKey, String mode, boolean enabled,
        boolean notImplemented) {
}

package com.flowcortex.llm.catalog;

/** Published inside an admin catalog write's transaction; the snapshot reloads after the write commits. */
record CatalogChanged() {
}

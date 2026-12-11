package com.flowcortex.llm.catalog;

import org.springframework.stereotype.Component;

/** The snapshot every reader sees: one reference, swapped whole by the loader, unprimed until the first load. */
@Component
class CatalogSnapshotHolder {

    private volatile CatalogSnapshot snapshot = CatalogSnapshot.unprimed();

    CatalogSnapshot get() {
        return snapshot;
    }

    void publish(CatalogSnapshot loaded) {
        this.snapshot = loaded;
    }
}

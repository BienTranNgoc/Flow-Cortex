package com.flowcortex.llm.catalog;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.llm.registry.ProviderRegistry;
import org.springframework.stereotype.Component;

/**
 * The {@link ModelCatalog} port over the in-memory snapshot. It holds no repository, so a read never reaches
 * the database; the readiness of each row's provider is read live at every resolve, so a provider configured
 * after the snapshot loaded serves its rows without a reload.
 */
@Component
class SnapshotModelCatalog implements ModelCatalog {

    private final CatalogSnapshotHolder holder;
    private final ProviderRegistry providers;

    SnapshotModelCatalog(CatalogSnapshotHolder holder, ProviderRegistry providers) {
        this.holder = holder;
        this.providers = providers;
    }

    @Override
    public ModelResolution resolve(String capability, String pin) {
        return ModelResolver.resolve(capability, pin, holder.get(),
                row -> AdapterReadiness.of(row.providerKey(), row.modelKey(), providers::find));
    }

    @Override
    public ModelResolution resolve(ModelResolveRequest request) {
        return ModelResolver.resolve(request, holder.get(),
                row -> AdapterReadiness.of(row.providerKey(), row.modelKey(), providers::find));
    }

    @Override
    public CapabilityState capabilityState(String capability) {
        CatalogSnapshot snapshot = holder.get();
        if (!snapshot.primed()) {
            return CapabilityState.UNPRIMED;
        }
        Boolean on = snapshot.capabilityOn().get(capability);
        if (on == null) {
            return CapabilityState.UNKNOWN;
        }
        return on ? CapabilityState.ON : CapabilityState.OFF;
    }
}

package com.flowcortex.llm.catalog;

import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.ModelOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Serves {@link CapabilityModels} from the model catalog: a row is runnable when it is enabled and implemented. */
@Service
class CapabilityModelsReader implements CapabilityModels {

    private final CatalogModelRepository models;

    CapabilityModelsReader(CatalogModelRepository models) {
        this.models = models;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, List<ModelOption>> runnable(Collection<String> capabilities) {
        Map<String, List<ModelOption>> byCapability = new LinkedHashMap<>();
        if (capabilities.isEmpty()) {
            return byCapability;
        }
        capabilities.forEach(capability -> byCapability.put(capability, new ArrayList<>()));
        models.findByCapabilityIn(byCapability.keySet()).stream()
                .filter(row -> row.enabled() && !row.notImplemented())
                .sorted(Comparator.comparing(CatalogModel::modelKey))
                .forEach(row -> byCapability.get(row.capability()).add(option(row)));
        return byCapability;
    }

    private static ModelOption option(CatalogModel row) {
        return new ModelOption(row.modelKey(), row.providerKey(), row.vendorLabel(), row.makerLabel(), row.tier());
    }
}

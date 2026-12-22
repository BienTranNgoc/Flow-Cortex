package com.flowcortex.llm.catalog;

/** An immutable copy of one model row as the resolver reads it. */
record ModelRow(String capability, String modelKey, String providerKey, String mode, boolean enabled,
        boolean notImplemented, String tier) {

    static ModelRow of(CatalogModelRepository.ModelFields fields) {
        return new ModelRow(fields.getCapability(), fields.getModelKey(), fields.getProviderKey(), fields.getMode(),
                fields.getEnabled(), fields.getNotImplemented(), fields.getTier());
    }
}

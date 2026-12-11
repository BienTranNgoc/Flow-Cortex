package com.flowcortex.llm.catalog;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.util.Optional;
import java.util.function.Function;

/**
 * Whether the registered provider behind a model row can run it. The provider whose key equals the row's
 * provider key is the adapter, whatever its category; only whether it is configured and whether it accepts the
 * model key is read, never which settings are missing.
 */
final class AdapterReadiness {

    private AdapterReadiness() {
    }

    static AdapterStatus of(String providerKey, String modelKey,
            Function<String, Optional<RegisteredProvider>> providers) {
        Optional<RegisteredProvider> provider = providers.apply(providerKey);
        if (provider.isEmpty()) {
            return AdapterStatus.PROVIDER_NOT_REGISTERED;
        }
        if (!provider.get().configStatus().configured()) {
            return AdapterStatus.PROVIDER_NOT_CONFIGURED;
        }
        return provider.get().acceptsModelKey(modelKey) ? AdapterStatus.READY : AdapterStatus.MODEL_NOT_ACCEPTED;
    }
}

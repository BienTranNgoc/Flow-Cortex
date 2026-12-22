package com.flowcortex.llm.image.ideogram;

import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.util.List;

/**
 * Ideogram as a registered image provider. It spends quota per image and has no free check, so the admin test
 * answers "not tested" without any request.
 */
public final class IdeogramRegisteredProvider implements RegisteredProvider {

    public static final String API_KEY_SETTING = "IDEOGRAM_API_KEY";

    private final boolean hasApiKey;

    public IdeogramRegisteredProvider(String apiKey) {
        this.hasApiKey = apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String key() {
        return IdeogramAdapter.PROVIDER_KEY;
    }

    @Override
    public ProviderCategory category() {
        return ProviderCategory.IMAGE;
    }

    @Override
    public ConfigStatus configStatus() {
        return hasApiKey ? new ConfigStatus(true, List.of()) : new ConfigStatus(false, List.of(API_KEY_SETTING));
    }

    @Override
    public boolean liveCheckable() {
        return false;
    }

    @Override
    public ProbeResult liveCheck() {
        return ProbeResult.notTested();
    }

    @Override
    public boolean acceptsModelKey(String modelKey) {
        return modelKey != null && IdeogramAdapter.MODEL_KEYS.contains(modelKey);
    }

    @Override
    public VendorModels listModels() {
        return new VendorModels(IdeogramAdapter.MODEL_KEYS.stream().sorted()
                .map(key -> new VendorModel(key, key)).toList(), null);
    }

    @Override
    public ProbeResult testModel(String modelKey) {
        return hasApiKey ? ProbeResult.notTested() : ProbeResult.missingConfig(configStatus().missingSettings());
    }

    @Override
    public List<SlotView> slots() {
        return List.of();
    }
}

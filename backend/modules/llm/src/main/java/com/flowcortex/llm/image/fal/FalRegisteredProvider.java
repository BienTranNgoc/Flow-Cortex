package com.flowcortex.llm.image.fal;

import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.util.List;

/**
 * fal as an image provider: its two models and its one setting. No free check exists, so the admin test sends
 * nothing; a generation is the only call that reaches fal.
 */
public final class FalRegisteredProvider implements RegisteredProvider {

    public static final String KEY = "fal";

    public static final String API_KEY_SETTING = "FAL_KEY";

    private static final List<VendorModel> MODELS = List.of(
            new VendorModel(FalImageAdapter.NANO_BANANA, "Nano Banana"),
            new VendorModel(FalImageAdapter.IMAGEN_4, "Imagen 4 Fast"));

    private final boolean hasApiKey;

    public FalRegisteredProvider(String apiKey) {
        this.hasApiKey = apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String key() {
        return KEY;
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
        return modelKey != null && FalImageAdapter.MODEL_KEYS.contains(modelKey);
    }

    @Override
    public VendorModels listModels() {
        return new VendorModels(MODELS, null);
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

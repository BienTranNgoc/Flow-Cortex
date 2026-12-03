package com.flowcortex.llm.image.gemini;

import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The Gemini image models as a registered provider. It shares the Gemini key with the text provider and has no
 * free check, so the admin tests answer "not tested" without a request.
 */
public final class GeminiImageRegisteredProvider implements RegisteredProvider {

    static final String API_KEY_SETTING = "GEMINI_API_KEY";

    private static final Map<String, String> DISPLAY_NAMES = Map.of(
            "nano-banana-pro", "Nano Banana Pro",
            "nano-banana-2", "Nano Banana 2",
            "nano-banana-2-lite", "Nano Banana 2 Lite");

    private final GeminiProperties properties;

    public GeminiImageRegisteredProvider(GeminiProperties properties) {
        this.properties = properties;
    }

    @Override
    public String key() {
        return GeminiImageAdapter.PROVIDER_KEY;
    }

    @Override
    public ProviderCategory category() {
        return ProviderCategory.IMAGE;
    }

    @Override
    public ConfigStatus configStatus() {
        boolean hasKey = properties.apiKey() != null && !properties.apiKey().isBlank();
        return hasKey ? new ConfigStatus(true, List.of()) : new ConfigStatus(false, List.of(API_KEY_SETTING));
    }

    @Override
    public boolean liveCheckable() {
        return false;
    }

    @Override
    public ProbeResult liveCheck() {
        return untested();
    }

    @Override
    public boolean acceptsModelKey(String modelKey) {
        return modelKey != null && GeminiImageAdapter.VENDOR_MODELS.containsKey(modelKey);
    }

    @Override
    public VendorModels listModels() {
        return new VendorModels(new TreeMap<>(DISPLAY_NAMES).entrySet().stream()
                .map(entry -> new VendorModel(entry.getKey(), entry.getValue())).toList(), null);
    }

    @Override
    public ProbeResult testModel(String modelKey) {
        return untested();
    }

    @Override
    public List<SlotView> slots() {
        return List.of();
    }

    private ProbeResult untested() {
        ConfigStatus status = configStatus();
        return status.configured() ? ProbeResult.notTested() : ProbeResult.missingConfig(status.missingSettings());
    }
}

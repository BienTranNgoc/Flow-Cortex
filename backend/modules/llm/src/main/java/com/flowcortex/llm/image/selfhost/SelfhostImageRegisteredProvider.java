package com.flowcortex.llm.image.selfhost;

import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.util.List;

/**
 * The self-hosted image server as a provider: configured only when {@code SELFHOST_IMAGE_BASE_URL} is a URL the
 * adapter accepts. No free check exists, so the admin test sends nothing.
 */
public final class SelfhostImageRegisteredProvider implements RegisteredProvider {

    public static final String KEY = "selfhost-image";

    public static final String BASE_URL_SETTING = "SELFHOST_IMAGE_BASE_URL";

    private static final List<VendorModel> MODELS = List.of(
            new VendorModel(SelfhostImageAdapter.FLUX_SCHNELL, "FLUX.1 schnell (self-hosted)"));

    private final boolean configured;

    public SelfhostImageRegisteredProvider(String baseUrl) {
        this.configured = SelfhostImageAdapter.parse(baseUrl).isPresent();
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
        return configured ? new ConfigStatus(true, List.of()) : new ConfigStatus(false, List.of(BASE_URL_SETTING));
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
        return modelKey != null && SelfhostImageAdapter.MODEL_KEYS.contains(modelKey);
    }

    @Override
    public VendorModels listModels() {
        return new VendorModels(MODELS, null);
    }

    @Override
    public ProbeResult testModel(String modelKey) {
        return configured ? ProbeResult.notTested() : ProbeResult.missingConfig(configStatus().missingSettings());
    }

    @Override
    public List<SlotView> slots() {
        return List.of();
    }
}

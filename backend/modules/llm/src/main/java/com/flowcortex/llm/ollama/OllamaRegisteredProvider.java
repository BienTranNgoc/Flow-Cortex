package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.registry.ProbeCodes;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ollama as a registered text provider: configured exactly when {@code OLLAMA_BASE_URL} is set, it accepts
 * {@code ollama/<tag>} keys. It has no free live check and no model discovery: its models are the shipped
 * descriptors. Logs one line per call with the model, outcome and latency only.
 */
final class OllamaRegisteredProvider implements RegisteredProvider {

    static final String KEY = "ollama";

    static final String BASE_URL_SETTING = "OLLAMA_BASE_URL";

    private static final Logger LOG = LoggerFactory.getLogger(OllamaRegisteredProvider.class);

    private static final String PREFIX = "ollama/";

    private static final int MAX_KEY_LENGTH = 128;

    private static final int TEST_MAX_OUTPUT_TOKENS = 256;

    private static final String TEST_PROMPT = "Answer with the JSON object {\"ok\": true}.";

    private static final String TEST_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"ok\":{\"type\":\"BOOLEAN\"}}}";

    private final OllamaProperties properties;

    private final ModelDescriptors descriptors;

    private final LlmClient llmClient;

    OllamaRegisteredProvider(OllamaProperties properties, ModelDescriptors descriptors, LlmClient llmClient) {
        this.properties = properties;
        this.descriptors = descriptors;
        this.llmClient = llmClient;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public ProviderCategory category() {
        return ProviderCategory.TEXT;
    }

    @Override
    public ConfigStatus configStatus() {
        return properties.hasBaseUrl() ? new ConfigStatus(true, List.of())
                : new ConfigStatus(false, List.of(BASE_URL_SETTING));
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
        return modelKey != null && modelKey.length() <= MAX_KEY_LENGTH && modelKey.length() > PREFIX.length()
                && modelKey.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    @Override
    public VendorModels listModels() {
        return new VendorModels(descriptors.all().stream().filter(descriptor -> KEY.equals(descriptor.providerKey()))
                .map(descriptor -> new VendorModel(descriptor.id(), descriptor.id())).toList(), null);
    }

    @Override
    public ProbeResult testModel(String modelKey) {
        if (!properties.hasBaseUrl()) {
            ProbeResult result = ProbeResult.missingConfig(configStatus().missingSettings());
            log(modelKey, result);
            return result;
        }
        LlmJsonRequest request = new LlmJsonRequest(modelKey, null, TEST_PROMPT, TEST_SCHEMA, 0.0,
                TEST_MAX_OUTPUT_TOKENS);
        long started = System.nanoTime();
        ProbeResult result = ProbeCodes.of(llmClient.generateJson(request), (System.nanoTime() - started) / 1_000_000);
        log(modelKey, result);
        return result;
    }

    @Override
    public List<SlotView> slots() {
        return List.of();
    }

    private static void log(String model, ProbeResult result) {
        LOG.info("llm.registry provider={} model={} outcome={} latency_ms={}", KEY, model,
                result.ok() ? "ok" : result.code(), result.latencyMs());
    }
}

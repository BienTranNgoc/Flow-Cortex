package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider;
import com.flowcortex.llm.registry.RegisteredProvider.ConfigStatus;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import com.flowcortex.llm.registry.RegisteredProvider.SlotView;
import com.flowcortex.llm.registry.RegisteredProvider.VendorModels;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class AdapterReadinessTest {

    private static final Function<String, Optional<RegisteredProvider>> NONE = key -> Optional.empty();

    private static Function<String, Optional<RegisteredProvider>> registry(RegisteredProvider... providers) {
        return key -> Arrays.stream(providers).filter(provider -> provider.key().equals(key)).findFirst();
    }

    @Test
    void aConfiguredProviderThatAcceptsTheModelIsReady() {
        var gemini = new FakeProvider("gemini", ProviderCategory.TEXT, true, Set.of("gemini-3.8-flash"));

        assertThat(AdapterReadiness.of("gemini", "gemini-3.8-flash", registry(gemini))).isEqualTo(AdapterStatus.READY);
    }

    @Test
    void aProviderThatIsNotRegisteredIsNotReady() {
        assertThat(AdapterReadiness.of("byteplus", "seedance-1-pro", NONE))
                .isEqualTo(AdapterStatus.PROVIDER_NOT_REGISTERED);
    }

    @Test
    void aProviderWithMissingSettingsIsNotConfigured() {
        var gemini = new FakeProvider("gemini", ProviderCategory.TEXT, false, Set.of("gemini-3.8-flash"));

        assertThat(AdapterReadiness.of("gemini", "gemini-3.8-flash", registry(gemini)))
                .isEqualTo(AdapterStatus.PROVIDER_NOT_CONFIGURED);
    }

    @Test
    void aModelTheProviderDoesNotAcceptIsNotAccepted() {
        var gemini = new FakeProvider("gemini", ProviderCategory.TEXT, true, Set.of("gemini-3.8-flash"));

        assertThat(AdapterReadiness.of("gemini", "imagen-4", registry(gemini)))
                .isEqualTo(AdapterStatus.MODEL_NOT_ACCEPTED);
    }

    @Test
    void aConfiguredOllamaProviderIsReadyForAnOllamaKeyAndNotForAGeminiKey() {
        var ollama = new FakeProvider("ollama", ProviderCategory.TEXT, true, Set.of("ollama/qwen2.5:3b"));

        assertThat(AdapterReadiness.of("ollama", "ollama/qwen2.5:3b", registry(ollama)))
                .isEqualTo(AdapterStatus.READY);
        assertThat(AdapterReadiness.of("ollama", "gemini-3.8-flash", registry(ollama)))
                .isEqualTo(AdapterStatus.MODEL_NOT_ACCEPTED);
    }

    @Test
    void anOllamaProviderWithoutABaseUrlIsNotConfigured() {
        var ollama = new FakeProvider("ollama", ProviderCategory.TEXT, false, Set.of("ollama/qwen2.5:3b"));

        assertThat(AdapterReadiness.of("ollama", "ollama/qwen2.5:3b", registry(ollama)))
                .isEqualTo(AdapterStatus.PROVIDER_NOT_CONFIGURED);
    }

    @Test
    void aConfiguredImageProviderThatAcceptsTheModelIsReady() {
        var fal = new FakeProvider("fal", ProviderCategory.IMAGE, true, Set.of("nano-banana", "imagen-4"));

        assertThat(AdapterReadiness.of("fal", "nano-banana", registry(fal))).isEqualTo(AdapterStatus.READY);
    }

    @Test
    void anImageProviderWithoutItsKeyIsNotConfigured() {
        var ideogram = new FakeProvider("ideogram", ProviderCategory.IMAGE, false, Set.of("ideogram-3"));

        assertThat(AdapterReadiness.of("ideogram", "ideogram-3", registry(ideogram)))
                .isEqualTo(AdapterStatus.PROVIDER_NOT_CONFIGURED);
    }

    @Test
    void aModelKeyOfAnotherProviderIsNotAccepted() {
        var fal = new FakeProvider("fal", ProviderCategory.IMAGE, true, Set.of("nano-banana", "imagen-4"));

        assertThat(AdapterReadiness.of("fal", "nano-banana-2", registry(fal)))
                .isEqualTo(AdapterStatus.MODEL_NOT_ACCEPTED);
    }

    /** A provider whose configuration is fixed at construction; only the members readiness reads are real. */
    static final class FakeProvider implements RegisteredProvider {

        private final String key;
        private final ProviderCategory category;
        private volatile boolean configured;
        private final Set<String> models;

        FakeProvider(String key, ProviderCategory category, boolean configured, Set<String> models) {
            this.key = key;
            this.category = category;
            this.configured = configured;
            this.models = models;
        }

        void configure(boolean value) {
            this.configured = value;
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public ProviderCategory category() {
            return category;
        }

        @Override
        public ConfigStatus configStatus() {
            return new ConfigStatus(configured, configured ? List.of() : List.of("api-key"));
        }

        @Override
        public boolean liveCheckable() {
            return false;
        }

        @Override
        public ProbeResult liveCheck() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean acceptsModelKey(String modelKey) {
            return models.contains(modelKey);
        }

        @Override
        public VendorModels listModels() {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProbeResult testModel(String modelKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SlotView> slots() {
            return List.of();
        }
    }
}

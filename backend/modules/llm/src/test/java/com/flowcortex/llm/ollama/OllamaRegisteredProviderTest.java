package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.descriptor.SeededModelDescriptors;
import com.flowcortex.llm.registry.ProbeCodes;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider.ConfigStatus;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import com.flowcortex.llm.registry.RegisteredProvider.VendorModel;
import com.flowcortex.llm.registry.RegisteredProvider.VendorModels;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OllamaRegisteredProviderTest {

    private final AtomicReference<LlmJsonRequest> probed = new AtomicReference<>();

    private final LlmClient router = new LlmClient() {
        @Override
        public LlmJsonResult generateJson(LlmJsonRequest request) {
            probed.set(request);
            return new LlmJsonResult.Answered("{\"ok\":true}", request.model(), 3, 4);
        }

        @Override
        public LlmTextResult generateText(LlmTextRequest request) {
            throw new UnsupportedOperationException();
        }
    };

    private OllamaRegisteredProvider provider(String baseUrl) {
        return new OllamaRegisteredProvider(new OllamaProperties(baseUrl), new SeededModelDescriptors(), router);
    }

    @Test
    void itIsTheOllamaTextProvider() {
        assertThat(provider("http://o/v1").key()).isEqualTo("ollama");
        assertThat(provider("http://o/v1").category()).isEqualTo(ProviderCategory.TEXT);
        assertThat(provider("http://o/v1").slots()).isEmpty();
        assertThat(provider("http://o/v1").liveCheckable()).isFalse();
        assertThat(provider("http://o/v1").liveCheck()).isEqualTo(ProbeResult.notTested());
    }

    @Test
    void itIsConfiguredExactlyWhenTheBaseUrlIsSet() {
        assertThat(provider("http://o/v1").configStatus()).isEqualTo(new ConfigStatus(true, List.of()));
        assertThat(provider("").configStatus()).isEqualTo(new ConfigStatus(false, List.of("OLLAMA_BASE_URL")));
        assertThat(provider("  ").configStatus().configured()).isFalse();
    }

    @Test
    void itAcceptsOnlyOllamaKeysWithATag() {
        OllamaRegisteredProvider provider = provider("http://o/v1");

        assertThat(provider.acceptsModelKey("ollama/qwen2.5:3b")).isTrue();
        assertThat(provider.acceptsModelKey("Ollama/Qwen")).isTrue();
        assertThat(provider.acceptsModelKey("ollama/")).isFalse();
        assertThat(provider.acceptsModelKey("qwen2.5:3b")).isFalse();
        assertThat(provider.acceptsModelKey("gemini-3.8-flash")).isFalse();
        assertThat(provider.acceptsModelKey(null)).isFalse();
        assertThat(provider.acceptsModelKey("ollama/" + "a".repeat(122))).isFalse();
        assertThat(provider.acceptsModelKey("ollama/" + "a".repeat(121))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void testModelReportsMissingConfigAndSendsNothingWithoutABaseUrl(String baseUrl) {
        ProbeResult result = provider(baseUrl).testModel("ollama/qwen2.5:3b");

        assertThat(result.code()).isEqualTo(ProbeCodes.MISSING_CONFIG);
        assertThat(result.missingSettings()).containsExactly("OLLAMA_BASE_URL");
        assertThat(probed.get()).isNull();
    }

    @Test
    void testModelProbesThroughTheRouterWhenConfigured() {
        ProbeResult result = provider("http://o/v1").testModel("ollama/qwen2.5:3b");

        assertThat(result.ok()).isTrue();
        assertThat(result.tested()).isTrue();
        assertThat(probed.get().model()).isEqualTo("ollama/qwen2.5:3b");
    }

    @Test
    void listModelsListsTheSeededOllamaDescriptors() {
        VendorModels models = provider("http://o/v1").listModels();

        assertThat(models.failure()).isNull();
        assertThat(models.models()).extracting(VendorModel::id)
                .containsExactly("ollama/qwen2.5:3b", "ollama/qwen3.5:4b");
    }
}

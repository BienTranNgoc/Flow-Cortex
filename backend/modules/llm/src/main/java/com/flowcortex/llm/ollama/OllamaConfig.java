package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Wires the Ollama model port over the module's one HTTP client, so the JVM proxy settings apply to it too. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OllamaProperties.class)
public class OllamaConfig {

    private static final Logger LOG = LoggerFactory.getLogger(OllamaConfig.class);

    @Bean
    OllamaModelPort ollamaModelPort(OllamaProperties properties, HttpClient geminiHttpClient) {
        return new OllamaModelPort(properties, readTimeout -> restClient(geminiHttpClient, readTimeout));
    }

    @Bean
    OllamaRegisteredProvider ollamaRegisteredProvider(OllamaProperties properties, ModelDescriptors descriptors,
            LlmClient llmClient) {
        return new OllamaRegisteredProvider(properties, descriptors, llmClient);
    }

    /**
     * One INFO line naming the host (never the path or a prompt) when the vendor is on; without a base URL,
     * one WARN per slot that lists an {@code ollama/} model, since those models are left out of every call.
     */
    @Bean
    InitializingBean ollamaBaseUrlCheck(OllamaProperties properties, GeminiSlotProperties slots) {
        return () -> {
            if (properties.hasBaseUrl()) {
                LOG.info("llm.ollama.enabled host={}", hostOf(properties.baseUrl()));
                return;
            }
            slots.slots().forEach((name, slot) -> {
                List<String> ollamaModels = slot.models().stream()
                        .filter(model -> ModelVendor.of(model) == ModelVendor.OLLAMA).toList();
                if (!ollamaModels.isEmpty()) {
                    LOG.warn("llm.ollama.unconfigured slot={} models={} reason=missing_base_url: these models are"
                            + " left out of every call until flowcortex.llm.ollama.base-url is set", name,
                            ollamaModels);
                }
            });
        };
    }

    private static String hostOf(String baseUrl) {
        try {
            String host = URI.create(baseUrl).getHost();
            return host == null ? "unknown" : host;
        } catch (IllegalArgumentException ex) {
            return "unknown";
        }
    }

    /** As the other vendor ports' clients: the module's HTTP client with the call's own read timeout. */
    static RestClient restClient(HttpClient http, Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(requests).build();
    }
}

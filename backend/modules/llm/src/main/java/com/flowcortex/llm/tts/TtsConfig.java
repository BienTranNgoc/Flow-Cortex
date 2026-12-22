package com.flowcortex.llm.tts;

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

/** Wires the TTS model port over the module's one HTTP client, so the JVM proxy settings apply to it too. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TtsProperties.class)
public class TtsConfig {

    private static final Logger LOG = LoggerFactory.getLogger(TtsConfig.class);

    @Bean
    TtsModelPort ttsModelPort(TtsProperties properties, HttpClient geminiHttpClient) {
        return new TtsModelPort(properties, readTimeout -> restClient(geminiHttpClient, readTimeout));
    }

    /**
     * One INFO line naming the host (never the path or a text) when the vendor is on; without a base URL,
     * one WARN per slot that lists a {@code tts/} model, since those models are left out of every call.
     */
    @Bean
    InitializingBean ttsBaseUrlCheck(TtsProperties properties, GeminiSlotProperties slots) {
        return () -> {
            if (properties.hasBaseUrl()) {
                LOG.info("llm.tts.enabled host={}", hostOf(properties.baseUrl()));
                return;
            }
            slots.slots().forEach((name, slot) -> {
                List<String> ttsModels = slot.models().stream()
                        .filter(model -> ModelVendor.of(model) == ModelVendor.TTS).toList();
                if (!ttsModels.isEmpty()) {
                    LOG.warn("llm.tts.unconfigured slot={} models={} reason=missing_base_url: these models are"
                            + " left out of every call until flowcortex.llm.tts.base-url is set", name, ttsModels);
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
    private static RestClient restClient(HttpClient http, Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(requests).build();
    }
}

package com.flowcortex.llm.ark;

import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import java.net.http.HttpClient;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the Ark model port over the module's one HTTP client, so the JVM proxy settings apply to it too. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ArkProperties.class)
public class ArkConfig {

    private static final Logger LOG = LoggerFactory.getLogger(ArkConfig.class);

    @Bean
    ArkModelPort arkModelPort(ArkProperties properties, HttpClient geminiHttpClient) {
        return new ArkModelPort(properties, readTimeout -> ArkFilesConfig.restClient(geminiHttpClient, readTimeout));
    }

    /**
     * Without a key every Ark model is left out of every chain, so a slot that lists one runs on its other
     * models only. One WARN per such slot at startup says so; it names models and no key.
     */
    @Bean
    InitializingBean arkKeyCheck(ArkProperties properties, GeminiSlotProperties slots) {
        return () -> {
            if (properties.hasApiKey()) {
                return;
            }
            slots.slots().forEach((name, slot) -> {
                List<String> arkModels = slot.models().stream()
                        .filter(model -> ModelVendor.of(model) == ModelVendor.ARK).toList();
                if (!arkModels.isEmpty()) {
                    LOG.warn("llm.ark.unkeyed slot={} models={} reason=missing_api_key: these models are left out"
                            + " of every call until flowcortex.llm.ark.api-key is set", name, arkModels);
                }
            });
        };
    }
}

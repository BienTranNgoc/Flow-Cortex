package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class OllamaPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OllamaProperties.class)
    static class Binding {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Test
    void theTextTimeoutDefaultsToOneHundredTenSecondsWhenUnset() {
        assertThat(new OllamaProperties("http://ollama.test/v1").textTimeout()).isEqualTo(Duration.ofSeconds(110));
        runner.run(context -> assertThat(context.getBean(OllamaProperties.class).textTimeout())
                .isEqualTo(Duration.ofSeconds(110)));
    }

    @Test
    void theTextTimeoutBindsFromTheProperty() {
        runner.withPropertyValues("flowcortex.llm.ollama.base-url=http://ollama.test/v1",
                "flowcortex.llm.ollama.text-timeout=5s")
                .run(context -> assertThat(context.getBean(OllamaProperties.class).textTimeout())
                        .isEqualTo(Duration.ofSeconds(5)));
    }

    @Test
    void theContextLengthDefaultsToTheComposeValueAndBindsFromTheProperty() {
        runner.run(context -> assertThat(context.getBean(OllamaProperties.class).contextLength()).isEqualTo(16_384));
        runner.withPropertyValues("flowcortex.llm.ollama.context-length=32768")
                .run(context -> assertThat(context.getBean(OllamaProperties.class).contextLength()).isEqualTo(32_768));
    }
}

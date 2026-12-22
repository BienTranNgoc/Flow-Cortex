package com.flowcortex.llm.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class EmbeddingPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(EmbeddingProperties.class)
    static class Binding {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Test
    void everySettingHasItsDefaultWhenUnset() {
        runner.run(context -> {
            EmbeddingProperties properties = context.getBean(EmbeddingProperties.class);
            assertThat(properties.model()).isEqualTo("gemini-embedding-001");
            assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(60));
            assertThat(properties.maxChars()).isEqualTo(2000);
            assertThat(properties.batchSize()).isEqualTo(16);
        });
        EmbeddingProperties direct = new EmbeddingProperties("ollama/bge-m3");
        assertThat(direct.model()).isEqualTo("ollama/bge-m3");
        assertThat(direct.timeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(direct.maxChars()).isEqualTo(2000);
        assertThat(direct.batchSize()).isEqualTo(16);
    }

    @Test
    void theSettingsBindFromTheirProperties() {
        runner.withPropertyValues("flowcortex.llm.embedding.model=ollama/bge-m3",
                "flowcortex.llm.embedding.timeout=90s", "flowcortex.llm.embedding.max-chars=1200",
                "flowcortex.llm.embedding.batch-size=4").run(context -> {
                    EmbeddingProperties properties = context.getBean(EmbeddingProperties.class);
                    assertThat(properties.model()).isEqualTo("ollama/bge-m3");
                    assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(90));
                    assertThat(properties.maxChars()).isEqualTo(1200);
                    assertThat(properties.batchSize()).isEqualTo(4);
                });
    }

    @Test
    void aBlankModelFallsBackToTheDefault() {
        runner.withPropertyValues("flowcortex.llm.embedding.model=")
                .run(context -> assertThat(context.getBean(EmbeddingProperties.class).model())
                        .isEqualTo("gemini-embedding-001"));
    }
}

package com.flowcortex.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmTimeouts;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.descriptor.SeededModelDescriptors;
import com.flowcortex.llm.ark.ArkConfig;
import com.flowcortex.llm.ark.ArkFiles;
import com.flowcortex.llm.ark.ArkModelPort;
import com.flowcortex.llm.catalog.SlotChainStore;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.ollama.OllamaConfig;
import com.flowcortex.llm.ollama.OllamaModelPort;
import com.flowcortex.llm.registry.ModelActivity;
import com.flowcortex.llm.tts.TtsConfig;
import com.flowcortex.llm.tts.TtsModelPort;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class GeminiConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(ModelActivity.class, () -> mock(ModelActivity.class))
            .withBean(CooldownGate.class, () -> mock(CooldownGate.class))
            .withBean(ArkFiles.class, () -> mock(ArkFiles.class))
            .withBean(ModelDescriptors.class, SeededModelDescriptors::new)
            .withBean(SlotChainStore.class, () -> mock(SlotChainStore.class))
            .withPropertyValues("flowcortex.llm.chat.default-model=gemini-3.5-flash", "flowcortex.llm.chat.attempts=1")
            .withUserConfiguration(GeminiConfig.class, ArkConfig.class, OllamaConfig.class, TtsConfig.class);

    @Test
    void theAnswerTimeoutDefaultsToTwentySecondsAndIsConfigurable() {
        runner.run(context -> assertThat(context.getBean(LlmTimeouts.class).answer())
                .isEqualTo(Duration.ofSeconds(20)));
        runner.withPropertyValues("flowcortex.llm.gemini.answer-timeout=35s")
                .run(context -> assertThat(context.getBean(LlmTimeouts.class).answer())
                        .isEqualTo(Duration.ofSeconds(35)));
    }

    @Test
    void slotsBindUnderTheGeminiBlockAndFeedTheSlotPort() {
        runner.withPropertyValues(
                "flowcortex.llm.gemini.slots.dub-translate.models=m1,m2",
                "flowcortex.llm.gemini.slots.dub-translate.attempts=3",
                "flowcortex.llm.gemini.slots.dub-translate.retry-waits=10s,30s",
                "flowcortex.llm.gemini.slots.dub-translate.call-timeout=60s").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(LlmSlots.class).jsonWorstCase("dub-translate"))
                            .isEqualTo(Duration.ofSeconds(440));
                    assertThat(context.getBean(LlmSlots.class).canServe("dub-translate")).isFalse();
                    assertThat(context.getBean("geminiHttpClient")).isInstanceOf(java.net.http.HttpClient.class);
                    assertThat(context.getBean(ArkModelPort.class).keyed()).isFalse();
                });
    }

    @Test
    void slotsStillBindAndTheWorstCaseIsUnchanged() {
        runner.withPropertyValues(
                "flowcortex.llm.gemini.slots.dub-translate.models=m1,m2",
                "flowcortex.llm.gemini.slots.dub-translate.attempts=3",
                "flowcortex.llm.gemini.slots.dub-translate.retry-waits=10s,30s",
                "flowcortex.llm.gemini.slots.dub-translate.call-timeout=60s",
                "flowcortex.llm.gemini.slots.with-reask.models=m1",
                "flowcortex.llm.gemini.slots.with-reask.attempts=1",
                "flowcortex.llm.gemini.slots.with-reask.call-timeout=10s",
                "flowcortex.llm.gemini.slots.with-reask.reask-unparseable=true").run(context -> {
                    assertThat(context).hasNotFailed();
                    LlmSlots slots = context.getBean(LlmSlots.class);
                    assertThat(slots.jsonWorstCase("dub-translate")).isEqualTo(Duration.ofSeconds(440));
                    assertThat(slots.jsonWorstCase("with-reask")).isEqualTo(Duration.ofSeconds(20));
                });
    }

    @Test
    void withoutAnArkKeyStartupWarnsOncePerSlotListingAnArkModel(CapturedOutput output) {
        runner.withPropertyValues(
                "flowcortex.llm.gemini.slots.mixed.models=gemini-3.8-flash,seed-2-0-mini-260428,glm-5-3-flash-260828",
                "flowcortex.llm.gemini.slots.mixed.attempts=1",
                "flowcortex.llm.gemini.slots.mixed.call-timeout=10s",
                "flowcortex.llm.gemini.slots.gemini-only.models=gemini-3.8-flash",
                "flowcortex.llm.gemini.slots.gemini-only.attempts=1",
                "flowcortex.llm.gemini.slots.gemini-only.call-timeout=10s").run(context -> {
                    assertThat(context).hasNotFailed();
                    String log = output.getAll();
                    assertThat(log.split("llm.ark.unkeyed", -1)).hasSize(2);
                    assertThat(log).contains("slot=mixed")
                            .contains("seed-2-0-mini-260428").contains("glm-5-3-flash-260828")
                            .doesNotContain("slot=gemini-only");
                });
    }

    @Test
    void withAnArkKeyStartupWarnsAboutNothing(CapturedOutput output) {
        runner.withPropertyValues(
                "flowcortex.llm.ark.api-key=k-ark",
                "flowcortex.llm.gemini.slots.mixed.models=gemini-3.8-flash,seed-2-0-mini-260428",
                "flowcortex.llm.gemini.slots.mixed.attempts=1",
                "flowcortex.llm.gemini.slots.mixed.call-timeout=10s").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(output.getAll()).doesNotContain("llm.ark.unkeyed").doesNotContain("k-ark");
                    assertThat(context.getBean(ArkModelPort.class).keyed()).isTrue();
                });
    }

    @Test
    void withoutAnOllamaBaseUrlThePortIsUnkeyedAndStartupWarnsOncePerSlotListingAnOllamaModel(
            CapturedOutput output) {
        runner.withPropertyValues(
                "flowcortex.llm.gemini.slots.mixed.models=ollama/qwen2.5:3b,gemini-3.8-flash",
                "flowcortex.llm.gemini.slots.mixed.attempts=1",
                "flowcortex.llm.gemini.slots.mixed.call-timeout=10s",
                "flowcortex.llm.gemini.slots.gemini-only.models=gemini-3.8-flash",
                "flowcortex.llm.gemini.slots.gemini-only.attempts=1",
                "flowcortex.llm.gemini.slots.gemini-only.call-timeout=10s").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OllamaModelPort.class).keyed()).isFalse();
                    String log = output.getAll();
                    assertThat(log.split("llm.ollama.unconfigured", -1)).hasSize(2);
                    assertThat(log).contains("slot=mixed").contains("ollama/qwen2.5:3b")
                            .doesNotContain("slot=gemini-only");
                });
    }

    @Test
    void withAnOllamaBaseUrlThePortIsKeyedAndStartupNamesOnlyTheHost(CapturedOutput output) {
        runner.withPropertyValues(
                "flowcortex.llm.ollama.base-url=http://ollama:11434/v1",
                "flowcortex.llm.gemini.slots.mixed.models=ollama/qwen2.5:3b,gemini-3.8-flash",
                "flowcortex.llm.gemini.slots.mixed.attempts=1",
                "flowcortex.llm.gemini.slots.mixed.call-timeout=10s").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OllamaModelPort.class).keyed()).isTrue();
                    assertThat(context.getBean(LlmSlots.class).canServe("mixed")).isTrue();
                    assertThat(context.getBean(LlmSlots.class).canSpeak("mixed")).isFalse();
                    assertThat(output.getAll()).contains("llm.ollama.enabled host=ollama")
                            .doesNotContain("llm.ollama.unconfigured").doesNotContain("11434");
                });
    }

    @Test
    void withoutATtsBaseUrlThePortIsUnkeyedAndStartupWarnsForTheSlotListingATtsModel(CapturedOutput output) {
        runner.withPropertyValues(
                "flowcortex.llm.gemini.slots.dub-speech.models=tts/vieneu-v3-turbo",
                "flowcortex.llm.gemini.slots.dub-speech.attempts=1",
                "flowcortex.llm.gemini.slots.dub-speech.call-timeout=10s").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(TtsModelPort.class).keyed()).isFalse();
                    assertThat(context.getBean(LlmSlots.class).canSpeak("dub-speech")).isFalse();
                    assertThat(output.getAll()).contains("llm.tts.unconfigured")
                            .contains("slot=dub-speech");
                });
    }

    @Test
    void withATtsBaseUrlTheSpeechSlotIsSpeakableWithoutAGeminiKeyAndStartupNamesOnlyTheHost(
            CapturedOutput output) {
        runner.withPropertyValues(
                "flowcortex.llm.tts.base-url=http://tts:8000",
                "flowcortex.llm.gemini.slots.dub-speech.models=tts/vieneu-v3-turbo",
                "flowcortex.llm.gemini.slots.dub-speech.attempts=1",
                "flowcortex.llm.gemini.slots.dub-speech.call-timeout=10s").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(TtsModelPort.class).keyed()).isTrue();
                    assertThat(context.getBean(LlmSlots.class).canSpeak("dub-speech")).isTrue();
                    assertThat(output.getAll()).contains("llm.tts.enabled host=tts")
                            .doesNotContain("llm.tts.unconfigured").doesNotContain("8000");
                });
    }

    @Test
    void theOneChatClientBeanIsTheVendorRouter() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(com.flowcortex.llm.api.LlmChatClient.class)).hasSize(1);
            assertThat(context.getBean(com.flowcortex.llm.api.LlmChatClient.class))
                    .isInstanceOf(com.flowcortex.llm.ollama.VendorRoutingLlmChatClient.class);
        });
    }

    @Test
    void theOneEmbeddingClientBeanIsTheVendorRouterOnGeminiByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(com.flowcortex.llm.api.LlmEmbeddingClient.class)).hasSize(1);
            com.flowcortex.llm.api.LlmEmbeddingClient client =
                    context.getBean(com.flowcortex.llm.api.LlmEmbeddingClient.class);
            assertThat(client).isInstanceOf(com.flowcortex.llm.ollama.VendorRoutingLlmEmbeddingClient.class);
            assertThat(client.model()).isEqualTo("gemini-embedding-001");
            assertThat(client.configured()).isFalse();
        });
    }

    @Test
    void anOllamaEmbeddingModelWithABaseUrlIsConfiguredWithoutAGeminiKey() {
        runner.withPropertyValues("flowcortex.llm.embedding.model=ollama/bge-m3",
                "flowcortex.llm.ollama.base-url=http://ollama:11434/v1").run(context -> {
                    assertThat(context).hasNotFailed();
                    com.flowcortex.llm.api.LlmEmbeddingClient client =
                            context.getBean(com.flowcortex.llm.api.LlmEmbeddingClient.class);
                    assertThat(client.model()).isEqualTo("ollama/bge-m3");
                    assertThat(client.configured()).isTrue();
                });
        runner.withPropertyValues("flowcortex.llm.embedding.model=ollama/bge-m3").run(context ->
                assertThat(context.getBean(com.flowcortex.llm.api.LlmEmbeddingClient.class).configured()).isFalse());
    }

    @Test
    void aSlotWithTheWrongNumberOfWaitsStopsStartupNamingTheSlot() {
        runner.withPropertyValues(
                "flowcortex.llm.gemini.slots.dub-speech.models=m1",
                "flowcortex.llm.gemini.slots.dub-speech.attempts=3",
                "flowcortex.llm.gemini.slots.dub-speech.retry-waits=10s",
                "flowcortex.llm.gemini.slots.dub-speech.call-timeout=60s").run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("dub-speech")
                            .hasStackTraceContaining("2 waits");
                });
    }
}

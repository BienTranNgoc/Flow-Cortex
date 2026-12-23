package com.flowcortex.llm.gemini;

import com.flowcortex.llm.api.EmbeddingProperties;
import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChats;
import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmTimeouts;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.ark.ArkFiles;
import com.flowcortex.llm.ark.ArkModelPort;
import com.flowcortex.llm.catalog.SlotChainStore;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.gateway.ChatChainProperties;
import com.flowcortex.llm.gateway.ChatGateway;
import com.flowcortex.llm.gateway.ModelPort;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gateway.SlotGateway;
import com.flowcortex.llm.gateway.SlotTelemetry;
import com.flowcortex.llm.ollama.OllamaChatClient;
import com.flowcortex.llm.ollama.OllamaEmbeddingClient;
import com.flowcortex.llm.ollama.OllamaLlmClient;
import com.flowcortex.llm.ollama.OllamaModelPort;
import com.flowcortex.llm.ollama.OllamaProperties;
import com.flowcortex.llm.ollama.VendorRoutingLlmChatClient;
import com.flowcortex.llm.ollama.VendorRoutingLlmClient;
import com.flowcortex.llm.ollama.VendorRoutingLlmEmbeddingClient;
import com.flowcortex.llm.registry.ModelActivity;
import com.flowcortex.llm.tts.TtsModelPort;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({GeminiProperties.class, GeminiSlotProperties.class, EmbeddingProperties.class,
        ChatChainProperties.class})
class GeminiConfig {

    @Bean
    LlmTimeouts llmTimeouts(GeminiProperties properties) {
        return properties::answerTimeout;
    }

    /** The one HTTP client of every JSON, speech and chat-stream call; the JVM proxy settings apply to it. */
    @Bean
    HttpClient geminiHttpClient(GeminiProperties properties) {
        return HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Bean
    LlmClient llmClient(GeminiProperties properties, OllamaProperties ollamaProperties, HttpClient geminiHttpClient,
            MeterRegistry meters, ObjectProvider<ObservationRegistry> observations) {
        ObservationRegistry registry = observations.getIfAvailable(() -> ObservationRegistry.NOOP);
        LlmClient gemini = new GeminiLlmClient(properties,
                GeminiAttempts.restClient(geminiHttpClient, properties.readTimeout()), meters, registry);
        return new VendorRoutingLlmClient(gemini,
                OllamaLlmClient.create(ollamaProperties, geminiHttpClient, meters, registry));
    }

    @Bean
    LlmSlots llmSlots(GeminiProperties properties, GeminiSlotProperties slots, HttpClient geminiHttpClient,
            MeterRegistry meters, ObjectProvider<ObservationRegistry> observations, ModelActivity modelActivity,
            ArkModelPort ark, OllamaModelPort ollama, TtsModelPort tts, CooldownGate cooldown,
            ArkFiles arkFiles) {
        SlotTelemetry telemetry = new SlotTelemetry(meters,
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
        ModelPort gemini = new GeminiModelPort(properties, slots,
                callTimeout -> GeminiAttempts.restClient(geminiHttpClient, callTimeout));
        return new SlotGateway(slots,
                Map.of(ModelVendor.GEMINI, gemini, ModelVendor.ARK, ark, ModelVendor.OLLAMA, ollama, ModelVendor.TTS,
                        tts),
                Thread::sleep, telemetry, modelActivity::activeByModelKey, cooldown, arkFiles);
    }

    @Bean
    LlmChatClient llmChatClient(GeminiProperties properties, OllamaProperties ollamaProperties,
            HttpClient geminiHttpClient, MeterRegistry meters, ModelDescriptors descriptors) {
        return new VendorRoutingLlmChatClient(
                new GeminiChatClient(properties, geminiHttpClient, meters, descriptors),
                OllamaChatClient.create(ollamaProperties, geminiHttpClient, meters));
    }

    @Bean
    LlmChats llmChats(LlmChatClient chat, SlotChainStore chains, ChatChainProperties settings,
            GeminiProperties properties, OllamaModelPort ollama, MeterRegistry meters, ModelActivity modelActivity,
            CooldownGate cooldown) {
        return new ChatGateway(chat,
                () -> chains.find(ChatGateway.SLOT).map(SlotChainStore.Chain::models).orElse(List.of()),
                model -> switch (ModelVendor.of(model)) {
                    case GEMINI -> properties.hasApiKey();
                    case OLLAMA -> ollama.keyed();
                    case ARK, TTS -> false;
                },
                modelActivity::activeByModelKey, cooldown, settings, Thread::sleep,
                new SlotTelemetry(meters, ObservationRegistry.NOOP));
    }

    @Bean
    LlmEmbeddingClient llmEmbeddingClient(GeminiProperties properties, EmbeddingProperties embedding,
            OllamaProperties ollamaProperties, HttpClient geminiHttpClient) {
        return new VendorRoutingLlmEmbeddingClient(
                new GeminiEmbeddingClient(properties,
                        GeminiAttempts.restClient(geminiHttpClient, properties.readTimeout()), embedding.model()),
                OllamaEmbeddingClient.create(ollamaProperties, embedding, geminiHttpClient), embedding);
    }
}

package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.flowcortex.llm.ark.ArkProperties;
import com.flowcortex.llm.cooldown.CooldownProperties;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import com.flowcortex.llm.ollama.OllamaProperties;
import com.flowcortex.llm.tts.TtsProperties;
import com.flowcortex.workflow.application.provider.DubProperties;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * Binds the shipped {@code application.yml} with its defaults, no Spring context: a YAML 1.1 scalar
 * such as an unquoted {@code off} would load as the boolean {@code false} and only show up here.
 */
class ShippedGeminiSlotsTest {

    private static StandardEnvironment environment;

    private static List<PropertySource<?>> shipped;

    @BeforeAll
    static void loadShippedConfig() throws IOException {
        environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        shipped = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        for (PropertySource<?> source : shipped) {
            environment.getPropertySources().addLast(source);
        }
    }

    private static GeminiSlotProperties bind() {
        return Binder.get(environment).bind("flowcortex.llm.gemini", GeminiSlotProperties.class).get();
    }

    private static GeminiSlotProperties bindWith(Map<String, Object> variables) {
        return Binder.get(environmentWith(variables)).bind("flowcortex.llm.gemini", GeminiSlotProperties.class).get();
    }

    /** The shipped file read with {@code variables} as the process environment. */
    private static StandardEnvironment environmentWith(Map<String, Object> variables) {
        StandardEnvironment withVariables = new StandardEnvironment();
        withVariables.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        withVariables.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        withVariables.getPropertySources().addFirst(new MapPropertySource("variables", variables));
        shipped.forEach(source -> withVariables.getPropertySources().addLast(source));
        return withVariables;
    }

    @Test
    void theShippedSlotsBindAndPassTheirChecks() {
        assertThatCode(ShippedGeminiSlotsTest::bind).doesNotThrowAnyException();

        assertThat(bind().slots()).containsOnlyKeys("dub-translate", "dub-audience", "dub-speech",
                "support-assistant", "image-inspection", "qa-questions", "run-insight", "chat-memory", "cv-check",
                "cv-rank");
    }

    @Test
    void theShippedThinkingIsOffForTranslateAndAssistantAndDefaultForSpeech() {
        List<Slot> slots = List.of(bind().slots().get("dub-translate"), bind().slots().get("support-assistant"),
                bind().slots().get("dub-speech"));

        assertThat(slots).extracting(Slot::thinking).containsExactly("off", "off", null);
    }

    @Test
    void theShippedThresholdsAreTheGlobalDefaultAndOffForTranslate() {
        GeminiSlotProperties properties = bind();

        assertThat(properties.safetyThreshold()).isEqualTo("BLOCK_MEDIUM_AND_ABOVE");
        assertThat(properties.slots().get("dub-translate").safetyThreshold()).isEqualTo("OFF");
        assertThat(properties.slots().get("support-assistant").safetyThreshold()).isNull();
    }

    @Test
    void theAudienceSlotTriesEachModelOnceWithinTheProxysPatienceAndFollowsTheTranslateModels() {
        Slot audience = bind().slots().get("dub-audience");

        assertThat(audience.attempts()).isEqualTo(1);
        assertThat(audience.thinking()).isEqualTo("off");
        assertThat(audience.safetyThreshold()).isEqualTo("OFF");
        assertThat(audience.models()).containsExactly("gemini-3.5-flash-lite", "gemini-3.8-flash");
        assertThat(audience.callTimeout().multipliedBy(audience.models().size())).isLessThan(Duration.ofSeconds(150));
        assertThat(bindWith(Map.of("FLOWCORTEX_DUB_TRANSLATE_MODELS", "ollama/a", "FLOWCORTEX_DUB_AUDIENCE_MODELS",
                "ollama/b")).slots().get("dub-audience").models()).containsExactly("ollama/b");
    }

    @Test
    void noShippedSlotListsAnArkModel() {
        assertThat(bind().slots().values()).allSatisfy(slot -> assertThat(slot.models())
                .noneMatch(model -> ModelVendor.of(model) == ModelVendor.ARK));
    }

    @Test
    void noShippedSlotListsAnOllamaModel() {
        assertThat(bind().slots().values()).allSatisfy(slot -> assertThat(slot.models())
                .noneMatch(model -> ModelVendor.of(model) == ModelVendor.OLLAMA));
    }

    @Test
    void theShippedModelsAndTimeoutsAreUnchangedWhenNothingIsSet() {
        Map<String, Slot> slots = bind().slots();
        List<String> lite = List.of("gemini-3.5-flash-lite");
        List<String> liteAndFlash = List.of("gemini-3.5-flash-lite", "gemini-3.8-flash");

        assertThat(slots.get("dub-translate").models()).isEqualTo(liteAndFlash);
        assertThat(slots.get("dub-translate").callTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(slots.get("support-assistant").models()).isEqualTo(liteAndFlash);
        assertThat(slots.get("support-assistant").callTimeout()).isEqualTo(Duration.ofSeconds(9));
        assertThat(slots.get("cv-check").models()).isEqualTo(liteAndFlash);
        assertThat(slots.get("cv-check").callTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(slots.get("cv-rank").models()).isEqualTo(lite);
        assertThat(slots.get("cv-rank").callTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(slots.get("qa-questions").models()).isEqualTo(lite);
        assertThat(slots.get("qa-questions").callTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(slots.get("run-insight").models()).isEqualTo(lite);
        assertThat(slots.get("run-insight").callTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(slots.get("chat-memory").models()).isEqualTo(List.of("gemini-3.8-flash", "gemini-3.5-flash-lite"));
        assertThat(slots.get("chat-memory").callTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(slots.get("dub-speech").models())
                .isEqualTo(List.of("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts"));
    }

    @Test
    void everyJsonSlotTakesItsModelsAndCallTimeoutFromTheEnvironmentAndSpeechDoesNot() {
        Map<String, Object> env = new HashMap<>();
        // The three model variables that existed before keep their names.
        env.put("FLOWCORTEX_DUB_TRANSLATE_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_SUPPORT_ASSISTANT_MODEL", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CV_CHECK_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CV_RANK_MODEL", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_QA_QUESTIONS_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_RUN_INSIGHT_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CHAT_MEMORY_MODELS", "ollama/qwen2.5:3b");
        // dub-audience has no models of its own here: it takes the translate slot's.
        for (String slot : List.of("DUB_TRANSLATE", "DUB_AUDIENCE", "SUPPORT_ASSISTANT", "CV_CHECK", "CV_RANK",
                "QA_QUESTIONS", "RUN_INSIGHT", "CHAT_MEMORY")) {
            env.put("FLOWCORTEX_" + slot + "_CALL_TIMEOUT", "180s");
        }

        Map<String, Slot> slots = bindWith(env).slots();

        assertThat(slots).hasSize(10);
        slots.forEach((name, slot) -> {
            if ("dub-speech".equals(name)) {
                assertThat(slot.models()).containsExactly("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts");
                assertThat(slot.callTimeout()).isEqualTo(Duration.ofSeconds(60));
            } else if ("image-inspection".equals(name)) {
                assertThat(slot.models()).containsExactly("gemini-3.5-flash-lite");
                assertThat(slot.callTimeout()).isEqualTo(Duration.ofSeconds(6));
            } else {
                assertThat(slot.models()).as(name).containsExactly("ollama/qwen2.5:3b");
                assertThat(slot.callTimeout()).as(name).isEqualTo(Duration.ofSeconds(180));
            }
        });
    }

    @Test
    void theOllamaBlockIsOffByDefaultAndTakesItsBaseUrlFromTheEnvironment() {
        assertThat(Binder.get(environment).bind("flowcortex.llm.ollama", OllamaProperties.class).get().baseUrl())
                .isEmpty();

        StandardEnvironment set = environmentWith(Map.<String, Object>of("OLLAMA_BASE_URL", "http://ollama:11434/v1"));

        assertThat(Binder.get(set).bind("flowcortex.llm.ollama", OllamaProperties.class).get().baseUrl())
                .isEqualTo("http://ollama:11434/v1");
    }

    @Test
    void theTtsBlockIsOffByDefaultAndTakesItsBaseUrlAndTimeoutFromTheEnvironment() {
        TtsProperties off = Binder.get(environment).bind("flowcortex.llm.tts", TtsProperties.class).get();

        assertThat(off.baseUrl()).isEmpty();
        assertThat(off.timeout()).isEqualTo(Duration.ofSeconds(60));

        TtsProperties on = Binder.get(environmentWith(Map.<String, Object>of("TTS_BASE_URL", "http://tts:8000",
                "TTS_TIMEOUT", "3m"))).bind("flowcortex.llm.tts", TtsProperties.class).get();

        assertThat(on.baseUrl()).isEqualTo("http://tts:8000");
        assertThat(on.timeout()).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void noShippedSlotListsATtsModel() {
        assertThat(bind().slots().values()).allSatisfy(slot -> assertThat(slot.models())
                .noneMatch(model -> ModelVendor.of(model) == ModelVendor.TTS));
    }

    @Test
    void theDubVoicesKeepTheirDefaultsAndTakeTheirNamesFromTheEnvironment() {
        assertThat(Binder.get(environment).bind("flowcortex.dub", DubProperties.class).get().voices())
                .containsEntry("female", "Kore").containsEntry("male", "Charon");

        StandardEnvironment set = environmentWith(Map.<String, Object>of("FLOWCORTEX_DUB_VOICE_FEMALE", "Trúc Ly",
                "FLOWCORTEX_DUB_VOICE_MALE", "Hải Đăng"));

        assertThat(Binder.get(set).bind("flowcortex.dub", DubProperties.class).get().voices())
                .containsEntry("female", "Trúc Ly").containsEntry("male", "Hải Đăng");
    }

    @Test
    void theDubSpeechModelsAndCallTimeoutCanBeSetFromTheEnvironmentToTheTtsService() {
        Slot speech = bindWith(Map.of("FLOWCORTEX_DUB_SPEECH_MODELS", "tts/vieneu-v3-turbo",
                "FLOWCORTEX_DUB_SPEECH_CALL_TIMEOUT", "180s")).slots().get("dub-speech");

        assertThat(speech.models()).containsExactly("tts/vieneu-v3-turbo");
        assertThat(speech.callTimeout()).isEqualTo(Duration.ofSeconds(180));
    }

    @Test
    void everyShippedSlotHasReaskOff() {
        assertThat(bind().slots()).hasSize(10).allSatisfy((name, slot) -> assertThat(slot.reask()).isFalse());
    }

    @Test
    void theArkBlockBindsWithAnEmptyKeyAndTheDefaultBaseUrl() {
        ArkProperties ark = Binder.get(environment).bind("flowcortex.llm.ark", ArkProperties.class).get();

        assertThat(ark.apiKey()).isEmpty();
        assertThat(ark.baseUrl()).isEqualTo("https://ark.ap-southeast.bytepluses.com/api/v3");
        assertThat(ark.strictSchemaModels()).isEmpty();
    }

    @Test
    void theCooldownBlockBindsToItsDefaults() {
        CooldownProperties cooldown = Binder.get(environment)
                .bind("flowcortex.llm.cooldown", CooldownProperties.class).get();

        assertThat(cooldown).isEqualTo(new CooldownProperties(true, 3, Duration.ofSeconds(5),
                Duration.ofSeconds(60), Duration.ofMillis(250)));
    }

    @Test
    void noSupportSettingNamesAModel() {
        assertThat(environment.containsProperty("flowcortex.support.assistant.model")).isFalse();
    }
}

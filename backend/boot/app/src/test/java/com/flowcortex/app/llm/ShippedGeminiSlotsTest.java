package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.flowcortex.llm.ark.ArkProperties;
import com.flowcortex.llm.cooldown.CooldownProperties;
import com.flowcortex.llm.descriptor.SeededModelDescriptors;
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

    private static final String LOCAL_MODEL = OllamaTextSeed.DEFAULT_MODEL_KEY;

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
                "cv-rank", "chat-script", "film-writer", "film-reviewer", "film-scene-check", "film-assistant");
    }

    @Test
    void theFilmAssistantIsAskedOnceForAtMostTwentySeconds() {
        Slot assistant = bind().slots().get("film-assistant");

        assertThat(assistant.attempts()).isEqualTo(1);
        assertThat(assistant.thinking()).isEqualTo("off");
        assertThat(assistant.jsonWorstCase()).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void theModelThatLooksAtAFilmClipIsAskedOnceForAtMostNinetySeconds() {
        Slot check = bind().slots().get("film-scene-check");

        assertThat(check.attempts()).isEqualTo(1);
        assertThat(check.thinking()).isEqualTo("off");
        assertThat(check.jsonWorstCase()).isEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void theChatScriptSlotTriesEachModelTwiceForAtMostFortySecondsACall() {
        Slot script = bind().slots().get("chat-script");

        assertThat(script.models()).containsExactly(LOCAL_MODEL);
        assertThat(script.attempts()).isEqualTo(2);
        assertThat(script.retryWaits()).containsExactly(Duration.ofSeconds(2));
        assertThat(script.callTimeout()).isEqualTo(Duration.ofSeconds(40));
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
        assertThat(audience.models()).containsExactly(LOCAL_MODEL);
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
    void everyTextCallRunsOnTheLocalModelsWhenNothingIsSet() {
        Map<String, Slot> slots = bind().slots();

        // A film script is longer than a local model's answer may be, and the local one sees no picture. A whole film
        // is long to read while its owner waits for the assistant.
        Map<String, List<String>> hosted = Map.of(
                "dub-speech", List.of("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts"),
                "film-writer", List.of("gemini-3.8-flash"),
                "film-reviewer", List.of("gemini-3.5-flash-lite"),
                "film-scene-check", List.of("gemini-3.5-flash-lite"),
                "film-assistant", List.of("gemini-3.5-flash-lite"));
        slots.forEach((name, slot) -> assertThat(slot.models()).as(name)
                .isEqualTo(hosted.getOrDefault(name, List.of(LOCAL_MODEL))));
        assertThat(environment.getProperty("flowcortex.chat.model")).isEqualTo(LOCAL_MODEL);
        assertThat(environment.getProperty("flowcortex.llm.chat.default-model")).isEqualTo(LOCAL_MODEL);
        assertThat(environment.getProperty("flowcortex.llm.text.default-model")).isEqualTo(LOCAL_MODEL);
        assertThat(environment.getProperty("flowcortex.llm.embedding.model")).isEqualTo("ollama/bge-m3");
    }

    @Test
    void theShippedTimeoutsStayUnderTheLimitsTheyAreBoundBy() {
        Map<String, Slot> slots = bind().slots();
        Duration proxyReadTimeout = Duration.ofSeconds(150);
        Duration answerTimeout = duration("flowcortex.llm.gemini.answer-timeout");

        assertThat(slots.get("support-assistant").jsonWorstCase()).isLessThanOrEqualTo(answerTimeout);
        assertThat(answerTimeout).isLessThan(proxyReadTimeout);
        // The recommend_jobs step runs at most two minutes (evaluate_cv three). A lookup embeds its query, waits 30 s for
        // the role's lock and 30 s for the job feed, embeds the postings (the last batch may begin just inside the
        // budget) and ranks them.
        assertThat(slots.get("cv-check").jsonWorstCase()).isLessThan(Duration.ofMinutes(2));
        assertThat(duration("flowcortex.llm.embedding.timeout").multipliedBy(2).plusSeconds(60)
                .plus(duration("flowcortex.cvcheck.embed-budget")).plus(slots.get("cv-rank").jsonWorstCase()))
                .isLessThan(Duration.ofMinutes(2));
        // The run page waits two minutes for an insight.
        assertThat(slots.get("run-insight").jsonWorstCase()).isLessThan(Duration.ofMinutes(2));
        assertThat(slots.get("qa-questions").jsonWorstCase())
                .isLessThan(duration("flowcortex.workflow.qa-review.generating-timeout"));
        assertThat(slots.get("chat-memory").jsonWorstCase().multipliedBy(2))
                .isLessThanOrEqualTo(duration("flowcortex.chat.memory.lease"));
        // ImageInspectionService gives one request's images 16 s in total.
        assertThat(slots.get("image-inspection").jsonWorstCase()).isLessThan(Duration.ofSeconds(16));
    }

    private static Duration duration(String property) {
        return Binder.get(environment).bind(property, Duration.class).get();
    }

    @Test
    void everyJsonSlotTakesItsModelsAndCallTimeoutFromTheEnvironmentAndSpeechDoesNot() {
        Map<String, Object> env = new HashMap<>();
        env.put("FLOWCORTEX_IMAGE_INSPECTION_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_DUB_TRANSLATE_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_SUPPORT_ASSISTANT_MODEL", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CV_CHECK_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CV_RANK_MODEL", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_QA_QUESTIONS_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_RUN_INSIGHT_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CHAT_MEMORY_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_FILM_WRITER_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_FILM_REVIEWER_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_FILM_SCENE_CHECK_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_FILM_ASSISTANT_MODELS", "ollama/qwen2.5:3b");
        env.put("FLOWCORTEX_CHAT_SCRIPT_MODELS", "ollama/qwen2.5:3b");
        // dub-audience has no models of its own here: it takes the translate slot's.
        for (String slot : List.of("DUB_TRANSLATE", "DUB_AUDIENCE", "SUPPORT_ASSISTANT", "CV_CHECK", "CV_RANK",
                "QA_QUESTIONS", "RUN_INSIGHT", "CHAT_MEMORY", "CHAT_SCRIPT", "FILM_WRITER",
                "FILM_REVIEWER", "FILM_SCENE_CHECK", "FILM_ASSISTANT")) {
            env.put("FLOWCORTEX_" + slot + "_CALL_TIMEOUT", "180s");
        }

        Map<String, Slot> slots = bindWith(env).slots();

        assertThat(slots).hasSize(15);
        slots.forEach((name, slot) -> {
            if ("dub-speech".equals(name)) {
                assertThat(slot.models()).containsExactly("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts");
                assertThat(slot.callTimeout()).isEqualTo(Duration.ofSeconds(60));
            } else if ("image-inspection".equals(name)) {
                assertThat(slot.models()).containsExactly("ollama/qwen2.5:3b");
                assertThat(slot.callTimeout()).isEqualTo(Duration.ofSeconds(15));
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
    void theOllamaWindowIsTheDefaultModelsContextAndFollowsTheServersVariable() {
        assertThat(environment.getProperty("flowcortex.llm.ollama.context-length", Integer.class)).isEqualTo(
                new SeededModelDescriptors().describe(LOCAL_MODEL).orElseThrow().limits().context());
        assertThat(environmentWith(Map.<String, Object>of("OLLAMA_CONTEXT_LENGTH", "32768"))
                .getProperty("flowcortex.llm.ollama.context-length")).isEqualTo("32768");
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
        assertThat(bind().slots()).hasSize(15).allSatisfy((name, slot) -> assertThat(slot.reask()).isFalse());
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

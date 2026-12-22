package com.flowcortex.llm.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ModelVendorTest {

    @Test
    void theFourArkPrefixesAreArk() {
        assertThat(ModelVendor.of("seed-2-0-mini-260428")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("dola-seed-2-1-turbo-260628")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("deepseek-v4-1-flash-261017")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("glm-5-3-flash-260828")).isEqualTo(ModelVendor.ARK);
    }

    @Test
    void prefixMatchIgnoresCase() {
        assertThat(ModelVendor.of("DeepSeek-v4")).isEqualTo(ModelVendor.ARK);
    }

    @Test
    void everyOtherIdIsGemini() {
        assertThat(ModelVendor.of("gemini-3.8-flash")).isEqualTo(ModelVendor.GEMINI);
        assertThat(ModelVendor.of("learnlm-2.0-flash")).isEqualTo(ModelVendor.GEMINI);
    }

    @Test
    void theTagIsTheLowerCaseVendorName() {
        assertThat(ModelVendor.GEMINI.tag()).isEqualTo("gemini");
        assertThat(ModelVendor.ARK.tag()).isEqualTo("ark");
        assertThat(ModelVendor.OLLAMA.tag()).isEqualTo("ollama");
    }

    @Test
    void theOllamaPrefixSelectsOllamaInAnyCase() {
        assertThat(ModelVendor.of("ollama/qwen2.5:3b")).isEqualTo(ModelVendor.OLLAMA);
        assertThat(ModelVendor.of("Ollama/qwen2.5:3b")).isEqualTo(ModelVendor.OLLAMA);
        assertThat(ModelVendor.of("OLLAMA/x")).isEqualTo(ModelVendor.OLLAMA);
    }

    @Test
    void ollamaWithoutASlashIsNotOllama() {
        assertThat(ModelVendor.of("ollama")).isEqualTo(ModelVendor.GEMINI);
        assertThat(ModelVendor.of("ollama-x")).isEqualTo(ModelVendor.GEMINI);
        assertThat(ModelVendor.of("qwen2.5:3b")).isEqualTo(ModelVendor.GEMINI);
    }

    @Test
    void arkAndGeminiIdsKeepTheirRouting() {
        assertThat(ModelVendor.of("seed-2-0-mini-260428")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("gemini-3.8-flash")).isEqualTo(ModelVendor.GEMINI);
    }

    @Test
    void theTtsPrefixSelectsTtsInAnyCase() {
        assertThat(ModelVendor.of("tts/vieneu-v3-turbo")).isEqualTo(ModelVendor.TTS);
        assertThat(ModelVendor.of("TTS/vieneu-v3-turbo")).isEqualTo(ModelVendor.TTS);
        assertThat(ModelVendor.TTS.tag()).isEqualTo("tts");
    }

    @Test
    void ttsWithoutASlashIsNotTts() {
        assertThat(ModelVendor.of("tts")).isEqualTo(ModelVendor.GEMINI);
        assertThat(ModelVendor.of("gemini-3.8-flash-tts")).isEqualTo(ModelVendor.GEMINI);
    }

    @Test
    void onlyGeminiAndTtsSpeak() {
        assertThat(ModelVendor.GEMINI.speaks()).isTrue();
        assertThat(ModelVendor.TTS.speaks()).isTrue();
        assertThat(ModelVendor.ARK.speaks()).isFalse();
        assertThat(ModelVendor.OLLAMA.speaks()).isFalse();
    }

    @Test
    void wireModelStripsTheTtsPrefixToo() {
        assertThat(ModelVendor.wireModel("tts/vieneu-v3-turbo")).isEqualTo("vieneu-v3-turbo");
    }

    @Test
    void wireModelStripsOnlyTheOllamaPrefix() {
        assertThat(ModelVendor.wireModel("ollama/x")).isEqualTo("x");
        assertThat(ModelVendor.wireModel("Ollama/qwen2.5:3b")).isEqualTo("qwen2.5:3b");
        assertThat(ModelVendor.wireModel("seed-2-0-mini-260428")).isEqualTo("seed-2-0-mini-260428");
        assertThat(ModelVendor.wireModel("gemini-3.8-flash")).isEqualTo("gemini-3.8-flash");
    }
}

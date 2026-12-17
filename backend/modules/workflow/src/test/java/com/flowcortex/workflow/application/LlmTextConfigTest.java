package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.ModelResolveRequest;
import org.junit.jupiter.api.Test;

class LlmTextConfigTest {

    private static final String SMILEY = "😀";

    @Test
    void emptyNullAndBlankConfigsProduceDefaults() {
        for (String raw : new String[] {null, "", "   ", "{}"}) {
            LlmTextConfig.Result result = LlmTextConfig.parse(raw);

            assertThat(result.fault()).as("config %s", raw).isNull();
            LlmTextConfig config = result.config();
            assertThat(config.prompt()).isNull();
            assertThat(config.systemInstruction()).isNull();
            assertThat(config.outputFormat()).isEqualTo("text");
            assertThat(config.responseSchemaJson()).isNull();
            assertThat(config.temperature()).isEqualTo(0.7);
            assertThat(config.maxOutputTokens()).isEqualTo(1024);
            assertThat(config.model()).isNull();
            assertThat(config.tier()).isNull();
        }
    }

    @Test
    void parsesAllFieldsForJsonModeWithSchemaAndPins() {
        String raw = """
                {
                  "prompt": "Summarize this",
                  "systemInstruction": "Be brief",
                  "outputFormat": "json",
                  "responseSchema": {"type": "object", "properties": {"summary": {"type": "string"}}},
                  "temperature": 0.25,
                  "maxOutputTokens": 2048,
                  "model": "gemini-2.5-pro",
                  "tier": "fast"
                }
                """;

        LlmTextConfig.Result result = LlmTextConfig.parse(raw);

        assertThat(result.fault()).isNull();
        LlmTextConfig config = result.config();
        assertThat(config.prompt()).isEqualTo("Summarize this");
        assertThat(config.systemInstruction()).isEqualTo("Be brief");
        assertThat(config.outputFormat()).isEqualTo("json");
        assertThat(config.responseSchemaJson()).contains("\"summary\"");
        assertThat(config.temperature()).isEqualTo(0.25);
        assertThat(config.maxOutputTokens()).isEqualTo(2048);
        assertThat(config.model()).isEqualTo("gemini-2.5-pro");
        assertThat(config.tier()).isEqualTo("fast");
    }

    @Test
    void blankAndNullPinsNormalizeToAbsent() {
        LlmTextConfig blankBoth = LlmTextConfig.parse("{\"model\":\"   \",\"tier\":\"\"}").config();
        assertThat(blankBoth.model()).isNull();
        assertThat(blankBoth.tier()).isNull();

        LlmTextConfig nullBoth = LlmTextConfig.parse("{\"model\":null,\"tier\":null}").config();
        assertThat(nullBoth.model()).isNull();
        assertThat(nullBoth.tier()).isNull();

        ModelResolveRequest request = blankBoth.resolveRequest(LlmTextProperties.DEFAULTS);
        assertThat(request).isEqualTo(new ModelResolveRequest("llm.text", null, null, "gemini-3.8-flash", true));
    }

    @Test
    void dualPinsCarryBothIntoResolveRequestSoModelWinsInResolver() {
        LlmTextConfig config = LlmTextConfig.parse("{\"model\":\"gemini-2.5-pro\",\"tier\":\"fast\"}").config();

        ModelResolveRequest request = config.resolveRequest(LlmTextProperties.DEFAULTS);

        assertThat(request).isEqualTo(new ModelResolveRequest(
                "llm.text", "gemini-2.5-pro", "fast", "gemini-3.8-flash", true));
    }

    @Test
    void rejectsNonTextualPins() {
        assertThat(LlmTextConfig.fault("{\"model\":123}")).contains("model: WRONG_TYPE");
        assertThat(LlmTextConfig.fault("{\"tier\":true}")).contains("tier: WRONG_TYPE");
    }

    @Test
    void rejectsResponseSchemaOutsideJsonModeOrWithNonObjectValue() {
        assertThat(LlmTextConfig.fault("{\"responseSchema\":{\"type\":\"object\"}}"))
                .contains("responseSchema:");
        assertThat(LlmTextConfig.fault("{\"outputFormat\":\"text\",\"responseSchema\":{\"type\":\"object\"}}"))
                .contains("responseSchema:");
        assertThat(LlmTextConfig.fault("{\"outputFormat\":\"json\",\"responseSchema\":null}"))
                .contains("responseSchema:");
        assertThat(LlmTextConfig.fault("{\"outputFormat\":\"json\",\"responseSchema\":\"string\"}"))
                .contains("responseSchema:");
        assertThat(LlmTextConfig.fault("{\"outputFormat\":\"json\",\"responseSchema\":[]}"))
                .contains("responseSchema:");
        assertThat(LlmTextConfig.fault("{\"outputFormat\":\"json\"}")).isNull();
    }

    @Test
    void rejectsUnknownKeysAndMalformedJson() {
        assertThat(LlmTextConfig.fault("{\"extra\":1}")).contains("extra: UNKNOWN_KEY");
        assertThat(LlmTextConfig.fault("[1,2]")).contains("config: WRONG_TYPE");
        assertThat(LlmTextConfig.fault("{not-json")).contains("config: WRONG_TYPE");
    }

    @Test
    void enforcesFieldTypesRangesAndCodePointLengths() {
        assertThat(LlmTextConfig.fault("{\"prompt\":\"" + SMILEY.repeat(32000) + "\"}")).isNull();
        assertThat(LlmTextConfig.fault("{\"prompt\":\"" + SMILEY.repeat(32001) + "\"}")).contains("prompt: TOO_LONG");
        assertThat(LlmTextConfig.fault("{\"prompt\":42}")).contains("prompt: WRONG_TYPE");

        assertThat(LlmTextConfig.fault("{\"systemInstruction\":\"" + SMILEY.repeat(8000) + "\"}")).isNull();
        assertThat(LlmTextConfig.fault("{\"systemInstruction\":\"" + SMILEY.repeat(8001) + "\"}"))
                .contains("systemInstruction: TOO_LONG");

        assertThat(LlmTextConfig.fault("{\"outputFormat\":\"xml\"}")).contains("outputFormat: NOT_IN_LIST");

        assertThat(LlmTextConfig.fault("{\"temperature\":0}")).isNull();
        assertThat(LlmTextConfig.fault("{\"temperature\":2}")).isNull();
        assertThat(LlmTextConfig.fault("{\"temperature\":-0.1}")).contains("temperature: OUT_OF_RANGE");
        assertThat(LlmTextConfig.fault("{\"temperature\":2.1}")).contains("temperature: OUT_OF_RANGE");
        assertThat(LlmTextConfig.fault("{\"temperature\":\"0.7\"}")).contains("temperature: WRONG_TYPE");

        assertThat(LlmTextConfig.fault("{\"maxOutputTokens\":1}")).isNull();
        assertThat(LlmTextConfig.fault("{\"maxOutputTokens\":8192}")).isNull();
        assertThat(LlmTextConfig.fault("{\"maxOutputTokens\":0}")).contains("maxOutputTokens: OUT_OF_RANGE");
        assertThat(LlmTextConfig.fault("{\"maxOutputTokens\":8193}")).contains("maxOutputTokens: OUT_OF_RANGE");
        assertThat(LlmTextConfig.fault("{\"maxOutputTokens\":10.5}")).contains("maxOutputTokens: WRONG_TYPE");
    }
}

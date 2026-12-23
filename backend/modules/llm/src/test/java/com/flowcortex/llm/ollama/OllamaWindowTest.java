package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The estimate behind the refusal of a prompt the server would cut. */
class OllamaWindowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static ObjectNode body(String userText, int answerCap) {
        ObjectNode body = JSON.createObjectNode().put("max_completion_tokens", answerCap);
        body.putArray("messages").addObject().put("role", "user").put("content", userText);
        return body;
    }

    @Test
    void vietnameseProseIsCountedAboveWhatTheModelMeasured() {
        String sentence = "Hôm nay trời đẹp, chúng tôi đi dạo quanh hồ và uống cà phê. ";
        String prose = sentence.repeat(30_000 / sentence.length() + 1).substring(0, 30_000);

        assertThat(OllamaWindow.textTokens(prose)).isBetween(7_336L, 10_500L);
    }

    @Test
    void digitsPunctuationAndOtherScriptsCountOneEachAndAnEmojiFour() {
        assertThat(OllamaWindow.textTokens("12.5|\n")).isEqualTo(6);
        assertThat(OllamaWindow.textTokens("你好")).isEqualTo(2);
        assertThat(OllamaWindow.textTokens("\uD83D\uDE00")).isEqualTo(4);
        assertThat(OllamaWindow.textTokens("")).isZero();
    }

    @Test
    void thePromptAndTheWholeAnswerCapMustFitTogether() {
        // 100 digits and one message's markers are 108 tokens.
        ObjectNode body = body("1".repeat(100), 50);

        assertThat(OllamaWindow.fits(body, 158)).isTrue();
        assertThat(OllamaWindow.fits(body, 157)).isFalse();
    }

    @Test
    void toolsToolCallsAndImagesCount() {
        ObjectNode tools = body("hi", 0);
        tools.putArray("tools").addObject().put("description", "1".repeat(200));
        ObjectNode calls = body("hi", 0);
        ((ObjectNode) calls.path("messages").path(0)).putArray("tool_calls").addObject().put("arguments",
                "1".repeat(200));
        ObjectNode image = JSON.createObjectNode();
        image.putArray("messages").addObject().putArray("content").addObject().put("type", "image_url")
                .putObject("image_url").put("url", "data:image/png;base64,AAAA");

        assertThat(OllamaWindow.fits(body("hi", 0), 200)).isTrue();
        assertThat(OllamaWindow.fits(tools, 200)).isFalse();
        assertThat(OllamaWindow.fits(calls, 200)).isFalse();
        assertThat(OllamaWindow.fits(image, 1_000)).isFalse();
        assertThat(OllamaWindow.fits(image, 1_100)).isTrue();
    }
}

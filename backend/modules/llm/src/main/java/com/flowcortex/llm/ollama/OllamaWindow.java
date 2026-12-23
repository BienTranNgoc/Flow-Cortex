package com.flowcortex.llm.ollama;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Whether a chat-completions request fits the server's context window. Ollama's OpenAI endpoint has no
 * {@code truncate} field and cuts by default: it drops the oldest messages, or the middle of a long prompt, and
 * answers from what is left without saying so (0.40.25: {@code server/prompt.go chatPrompt},
 * {@code llm/llama_server.go completionPromptForRequest}). So a request that may not fit is refused before it is sent.
 *
 * <p>The size is an estimate, because the server offers no token count. Letters and spaces count 3.5 to a token: Qwen
 * 3.5 took 7,336 tokens for 30,000 characters of Vietnamese prose, 4.1 a token. Digits, punctuation and line breaks,
 * which fill a table, and letters of other scripts count one each, and a character beyond the basic plane its four
 * bytes. Prose is therefore counted about a quarter too long, which refuses a request that only just fits.
 * shortcut: long runs of letters that are no words (ids, encoded data) are counted too short, count with the model's
 * tokenizer if such prompts appear.
 */
final class OllamaWindow {

    private static final double LETTERS_PER_TOKEN = 3.5;

    /** The template's markers around one message. */
    private static final int MESSAGE_TOKENS = 8;

    /**
     * About a 1024 x 1024 image. A larger one can take more; the server then refuses the request itself, since it
     * cannot shift the context of a model that reads images.
     */
    private static final int IMAGE_TOKENS = 1024;

    private OllamaWindow() {
    }

    /** Whether the messages and tools of {@code body} and its whole answer cap fit in {@code contextLength} tokens. */
    static boolean fits(ObjectNode body, int contextLength) {
        long tokens = body.path("max_completion_tokens").asInt(0);
        for (JsonNode message : body.path("messages")) {
            tokens += MESSAGE_TOKENS + contentTokens(message.path("content"));
            if (message.has("tool_calls")) {
                tokens += textTokens(message.path("tool_calls").toString());
            }
        }
        if (body.has("tools")) {
            tokens += textTokens(body.path("tools").toString());
        }
        return tokens <= contextLength;
    }

    private static long contentTokens(JsonNode content) {
        if (content.isString()) {
            return textTokens(content.asString());
        }
        long tokens = 0;
        for (JsonNode part : content) {
            tokens += part.has("image_url") ? IMAGE_TOKENS : textTokens(part.path("text").asString(""));
        }
        return tokens;
    }

    static long textTokens(String text) {
        long letters = 0;
        long others = 0;
        for (int i = 0; i < text.length();) {
            int character = text.codePointAt(i);
            i += Character.charCount(character);
            if (character == ' ' || isLatinLetter(character)) {
                letters++;
            } else {
                others += Character.isSupplementaryCodePoint(character) ? 4 : 1;
            }
        }
        return (long) Math.ceil(letters / LETTERS_PER_TOKEN) + others;
    }

    /** Latin with its accents, Vietnamese included. */
    private static boolean isLatinLetter(int character) {
        return Character.isLetter(character)
                && (character < 0x250 || character >= 0x1E00 && character < 0x1F00);
    }
}

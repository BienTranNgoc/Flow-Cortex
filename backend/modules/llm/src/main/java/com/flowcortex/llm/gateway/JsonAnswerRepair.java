package com.flowcortex.llm.gateway;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an almost-JSON model answer into strict JSON, locally and without another request. Tiers run
 * in order and the first that yields a JSON object or array wins: a code fence, a lenient parse, a
 * lenient parse after collapsing {@code \\"} to {@code \"}, then the first top-level {@code {…}} that
 * parses strictly. The result is re-serialized strictly.
 */
public final class JsonAnswerRepair {

    public enum Tier {
        FENCE, LENIENT, UNESCAPE, EMBEDDED
    }

    public record Repaired(String json, Tier tier) {
    }

    // Trailing tokens fail the parse: "{...} {...}" is two documents, not one strict answer.
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private static final JsonMapper LENIENT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA,
                    JsonReadFeature.ALLOW_SINGLE_QUOTES,
                    JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES,
                    JsonReadFeature.ALLOW_JAVA_COMMENTS,
                    JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
            .build();

    private static final Pattern FENCE = Pattern.compile("```[A-Za-z0-9_+-]*[ \\t]*\\R?(.*?)```", Pattern.DOTALL);
    private static final String DOUBLE_ESCAPED_QUOTE = "\\\\\"";
    private static final String ESCAPED_QUOTE = "\\\"";

    private JsonAnswerRepair() {
    }

    /**
     * The strict JSON of an answer that ended normally and is not strict JSON already. Empty when the
     * text is blank, was truncated, is already strict JSON (the caller parses it as it is) or no tier
     * yields an object or array.
     */
    public static Optional<Repaired> repair(String text, boolean endedNormally) {
        if (!endedNormally || text == null || text.isBlank() || isStrict(text)) {
            return Optional.empty();
        }
        String body = text.strip();
        Optional<String> fenced = fencedBody(body);
        if (fenced.isPresent()) {
            Optional<String> json = parse(STRICT, fenced.get()).map(JsonAnswerRepair::write);
            if (json.isPresent()) {
                return Optional.of(new Repaired(json.get(), Tier.FENCE));
            }
            body = fenced.get();
        }
        Optional<String> lenient = parse(LENIENT, body).map(JsonAnswerRepair::write);
        if (lenient.isPresent()) {
            return Optional.of(new Repaired(lenient.get(), Tier.LENIENT));
        }
        if (body.contains(DOUBLE_ESCAPED_QUOTE)) {
            Optional<String> unescaped = parse(LENIENT, body.replace(DOUBLE_ESCAPED_QUOTE, ESCAPED_QUOTE))
                    .map(JsonAnswerRepair::write);
            if (unescaped.isPresent()) {
                return Optional.of(new Repaired(unescaped.get(), Tier.UNESCAPE));
            }
        }
        return embeddedObject(text).map(json -> new Repaired(json, Tier.EMBEDDED));
    }

    private static boolean isStrict(String text) {
        try {
            STRICT.readTree(text);
            return true;
        } catch (JacksonException e) {
            return false;
        }
    }

    private static Optional<String> fencedBody(String text) {
        Matcher matcher = FENCE.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String inner = matcher.group(1).strip();
        return inner.isEmpty() ? Optional.empty() : Optional.of(inner);
    }

    private static Optional<String> embeddedObject(String text) {
        int from = text.indexOf('{');
        while (from >= 0) {
            int close = closingBrace(text, from);
            if (close < 0) {
                return Optional.empty();
            }
            Optional<JsonNode> parsed = parse(STRICT, text.substring(from, close + 1));
            if (parsed.isPresent()) {
                return Optional.of(write(parsed.get()));
            }
            from = text.indexOf('{', close + 1);
        }
        return Optional.empty();
    }

    /** The index of the brace closing the one at {@code open}, braces inside strings ignored; -1 when unclosed. */
    private static int closingBrace(String text, int open) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private static Optional<JsonNode> parse(JsonMapper mapper, String text) {
        try {
            JsonNode node = mapper.readTree(text);
            return node != null && (node.isObject() || node.isArray()) ? Optional.of(node) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private static String write(JsonNode node) {
        return STRICT.writeValueAsString(node);
    }
}

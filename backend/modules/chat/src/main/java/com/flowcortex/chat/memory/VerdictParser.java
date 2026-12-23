package com.flowcortex.chat.memory;

import com.flowcortex.chat.memory.Verdict.Op;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the model's JSON answer into verdicts, item by item: an item that is not an object, names an unknown
 * op or an invalid key, has no usable value, or holds contact details is skipped and the rest are kept. Pure;
 * never echoes the text it was given.
 */
final class VerdictParser {

    static final int MAX_LABEL = 80;
    static final int MAX_VALUE = 300;

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** {@code malformed} when the text is not a JSON object at all; an object without usable items is not. */
    record Parsed(boolean malformed, List<Verdict> verdicts) {
    }

    private VerdictParser() {
    }

    static Parsed parse(String json) {
        JsonNode root;
        try {
            root = json == null ? null : MAPPER.readTree(json);
        } catch (JacksonException e) {
            return new Parsed(true, List.of());
        }
        if (root == null || !root.isObject()) {
            return new Parsed(true, List.of());
        }
        JsonNode ops = root.path("ops");
        List<Verdict> verdicts = new ArrayList<>();
        if (ops.isArray()) {
            for (JsonNode item : ops) {
                item(item).ifPresent(verdicts::add);
            }
        }
        return new Parsed(false, List.copyOf(verdicts));
    }

    private static Optional<Verdict> item(JsonNode item) {
        if (!item.isObject()) {
            return Optional.empty();
        }
        Optional<Op> op = op(text(item, "op"));
        Optional<String> key = FactText.key(text(item, "factKey"));
        if (op.isEmpty() || key.isEmpty()) {
            return Optional.empty();
        }
        if (op.get() == Op.DELETE) {
            return Optional.of(new Verdict(Op.DELETE, key.get(), null, null));
        }
        String value = FactText.sanitize(text(item, "value"), MAX_VALUE);
        String label = FactText.sanitize(text(item, "label"), MAX_LABEL);
        if (value.isEmpty() || FactText.looksLikeContact(value) || FactText.looksLikeContact(label)) {
            return Optional.empty();
        }
        return Optional.of(new Verdict(op.get(), key.get(), label.isEmpty() ? key.get() : label, value,
                MemoryTopic.of(text(item, "topic").strip().toLowerCase(Locale.ROOT)).orElse(null)));
    }

    private static Optional<Op> op(String name) {
        return switch (name.strip().toLowerCase(Locale.ROOT)) {
            case "add" -> Optional.of(Op.ADD);
            case "update" -> Optional.of(Op.UPDATE);
            case "delete" -> Optional.of(Op.DELETE);
            default -> Optional.empty();
        };
    }

    private static String text(JsonNode item, String field) {
        JsonNode value = item.path(field);
        return value.isString() ? value.asString() : "";
    }
}

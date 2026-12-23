package com.flowcortex.chat.memory;

import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.shared.web.LocalizedMessage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** A member's own wording of a fact, held to the rules of a learned one: one line, bounded, no contact details. */
public record FactEdit(MemoryTopic topic, String label, String value) {

    /** @throws ChatProblemException 400 {@code validation-failed} naming {@code topic}, {@code label} or {@code value} */
    public static FactEdit of(String topic, String label, String value) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        Optional<MemoryTopic> known = MemoryTopic.of(topic);
        if (known.isEmpty()) {
            errors.put("topic", new LocalizedMessage("chat.memory.topic.invalid"));
        }
        String cleanLabel = text("label", label, VerdictParser.MAX_LABEL,
                new LocalizedMessage("chat.memory.label.invalid", VerdictParser.MAX_LABEL), errors);
        String cleanValue = text("value", value, VerdictParser.MAX_VALUE,
                new LocalizedMessage("chat.memory.value.invalid", VerdictParser.MAX_VALUE), errors);
        if (!errors.isEmpty()) {
            throw ChatProblemException.validationFailed(errors);
        }
        return new FactEdit(known.orElseThrow(), cleanLabel, cleanValue);
    }

    private static String text(
            String field, String raw, int max, LocalizedMessage invalid, Map<String, LocalizedMessage> errors) {
        String clean = FactText.sanitize(raw, Integer.MAX_VALUE);
        if (clean.isEmpty() || clean.codePointCount(0, clean.length()) > max) {
            errors.put(field, invalid);
        } else if (FactText.looksLikeContact(clean)) {
            errors.put(field, new LocalizedMessage("chat.memory.contact"));
        }
        return clean;
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A member's checked answers to a workflow's input form. Every start, a batch row, a schedule, a chat card and a
 * called workflow included, is checked here, so the same answer is accepted or refused everywhere.
 *
 * <p>A field that is left out takes its default; one sent blank is an empty answer. {@code values} maps each answered
 * field to the text a step reads for {@code {input:key}}: a yes-or-no answer reads {@code yes} or {@code no}, a
 * number is written without an exponent, a file is its name.
 */
record InputAnswers(Map<String, String> values, String text, List<Upload> uploads) {

    static final String CODE = "INPUT_FORM_INVALID";
    static final String FORM_CHANGED = "INPUT_FORM_CHANGED";
    /** Longest JSON text of one start's answers, refused before it is stored and when it is read back. */
    static final int MAX_JSON_CHARS = 100_000;

    private static final int MAX_LINK = 2_048;
    private static final int MAX_FILE_NAME = 255;
    private static final int MAX_NUMBER_CHARS = 40;
    private static final int MAX_NUMBER_DIGITS = 30;
    private static final int MAX_NUMBER_SCALE = 20;
    private static final String PREFIX = "values.";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<LinkedHashMap<String, Object>> VALUES = new TypeReference<>() { };
    private static final TypeReference<LinkedHashMap<String, String>> TEXTS = new TypeReference<>() { };

    /** A file answer: the upload the member made and its display name. */
    record Upload(String key, UUID id, String name) {
    }

    /** One checked answer; exactly one of {@code reason} and {@code text} is set, {@code upload} for a file only. */
    private record Answer(String text, UUID upload, LocalizedMessage reason) {

        static Answer of(String text) {
            return new Answer(text, null, null);
        }

        static Answer refused(LocalizedMessage reason) {
            return new Answer(null, null, reason);
        }
    }

    /**
     * @param json the answers as a JSON object of field key to value, as a batch row, a schedule and a chat card keep
     *     them; anything else counts as no answers sent
     * @throws UnprocessableEntityException {@link #CODE} with one reason per refused field ({@code values.key})
     */
    static InputAnswers check(List<InputField> fields, String json) {
        return check(fields, sent(json));
    }

    /** The unchecked answers of such a JSON text; refused as {@link #check(List, String)} says. */
    static Map<String, Object> sent(String json) {
        Map<String, Object> sent = null;
        if (json != null && json.length() <= MAX_JSON_CHARS && json.stripLeading().startsWith("{")) {
            try {
                sent = JSON.readValue(json, VALUES);
            } catch (JsonProcessingException e) {
                sent = null;
            }
        }
        if (sent == null) {
            throw valuesRequired();
        }
        return sent;
    }

    private static UnprocessableEntityException valuesRequired() {
        return new UnprocessableEntityException(new LocalizedMessage("workflow.form.valuesRequired"), CODE);
    }

    /**
     * Refuses a start that speaks of a form the workflow does not have, or that leaves out the answers of the one it
     * has: {@code answered} says the caller holds answers.
     */
    static void requireSameKind(List<InputField> fields, boolean answered) {
        if (fields.isEmpty() && answered) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.form.changed"), FORM_CHANGED);
        }
        if (!fields.isEmpty() && !answered) {
            throw valuesRequired();
        }
    }

    /** {@link #check(List, String)} over the answers themselves. */
    static InputAnswers check(List<InputField> fields, Map<String, Object> sent) {
        Map<String, LocalizedMessage> errors = errors(fields, sent);
        if (!errors.isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.form.invalid"), CODE, errors);
        }
        Map<String, String> values = new LinkedHashMap<>();
        List<Upload> uploads = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        for (InputField field : fields) {
            Object value = valueOf(field, sent);
            if (isBlank(value)) {
                continue;
            }
            Answer answer = answer(field, value);
            values.put(field.key(), answer.text());
            lines.add(field.label() + ": " + answer.text());
            if (answer.upload() != null) {
                uploads.add(new Upload(field.key(), answer.upload(), answer.text()));
            }
        }
        List<InputField> written = fields.stream().filter(field -> !field.takesFile()).toList();
        String text = written.size() == 1 && uploads.isEmpty() ? values.get(written.getFirst().key())
                : String.join("\n", lines);
        return new InputAnswers(values, text == null || text.isEmpty() ? null : text, uploads);
    }

    /** One reason per refused field, keyed {@code values.key}; empty when every answer is accepted. */
    static Map<String, LocalizedMessage> errors(List<InputField> fields, Map<String, Object> sent) {
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        Map<String, String> read = new LinkedHashMap<>();
        for (InputField field : fields) {
            Object value = valueOf(field, sent);
            if (isBlank(value)) {
                if (field.required()) {
                    errors.put(PREFIX + field.key(), new LocalizedMessage("workflow.form.value.required"));
                }
                continue;
            }
            Answer answer = answer(field, value);
            if (answer.reason() != null) {
                errors.put(PREFIX + field.key(), answer.reason());
            } else {
                read.put(field.key(), answer.text());
            }
        }
        List<String> known = fields.stream().map(InputField::key).toList();
        sent.keySet().stream().filter(key -> !known.contains(key)).limit(InputForm.MAX_FIELDS).forEach(key ->
                errors.put(PREFIX + key, new LocalizedMessage("workflow.form.value.unknown")));
        // Both texts are stored: what was sent by a batch row or a schedule, what is read by a run or a chat card.
        if (errors.isEmpty() && Math.max(write(sent).length(), write(read).length()) > MAX_JSON_CHARS) {
            fields.stream().map(InputField::key)
                    .max(Comparator.comparingInt(key -> read.getOrDefault(key, "").length()))
                    .ifPresent(key -> errors.put(PREFIX + key, new LocalizedMessage("workflow.form.tooLong")));
        }
        return errors;
    }

    /** Why {@code value} is not an answer to {@code field}, or null when it is one. */
    static LocalizedMessage fault(InputField field, Object value) {
        return answer(field, value).reason();
    }

    /** The stored {@code values} of a run, or null for a run of a workflow without a form. */
    String valuesJson() {
        return write(values);
    }

    /** Null for a run without a form, which is not a run whose form was left empty. */
    static Map<String, String> readValues(String stored) {
        if (stored == null) {
            return null;
        }
        try {
            return JSON.readValue(stored, TEXTS);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a run holds form values that are not a JSON object", e);
        }
    }

    static String write(Map<String, ?> values) {
        try {
            return JSON.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("form values could not be written", e);
        }
    }

    static boolean isWritable(BigDecimal number) {
        return number.precision() <= MAX_NUMBER_DIGITS && Math.abs(number.scale()) <= MAX_NUMBER_SCALE;
    }

    /** NUL and a lone surrogate cannot be stored in a text or jsonb column. */
    static boolean isUnstorable(String text) {
        return text.codePoints().anyMatch(point -> point == 0
                || point >= Character.MIN_SURROGATE && point <= Character.MAX_SURROGATE);
    }

    private static Object valueOf(InputField field, Map<String, Object> sent) {
        return sent.containsKey(field.key()) ? sent.get(field.key()) : field.defaultValue();
    }

    private static boolean isBlank(Object value) {
        return value == null || value instanceof String text && text.isBlank();
    }

    private static Answer answer(InputField field, Object value) {
        return switch (field.type()) {
            case InputField.SHORT_TEXT -> text(field, value, InputForm.MAX_SHORT_TEXT, false);
            case InputField.LONG_TEXT -> text(field, value, InputForm.MAX_LONG_TEXT, true);
            case InputField.NUMBER -> number(field, value);
            case InputField.YES_NO -> yesNo(value);
            case InputField.CHOICE -> choice(field, value);
            case InputField.DATE -> date(value);
            case InputField.LINK -> link(value);
            case InputField.FILE -> file(value);
            default -> throw new IllegalStateException("unknown input field type " + field.type());
        };
    }

    private static Answer text(InputField field, Object value, int longest, boolean lines) {
        int max = field.maxLength() == null ? longest : Math.min(field.maxLength(), longest);
        String text = value instanceof String || value instanceof Number ? value.toString().strip() : null;
        if (text == null || isUnstorable(text)) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.text"));
        }
        if (text.codePointCount(0, text.length()) > max) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.tooLong", max));
        }
        if (!lines && text.chars().anyMatch(c -> c == '\n' || c == '\r')) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.oneLine"));
        }
        return Answer.of(text);
    }

    private static Answer number(InputField field, Object value) {
        String text = value instanceof String || value instanceof Number ? value.toString().strip() : "";
        BigDecimal number;
        try {
            number = text.length() > MAX_NUMBER_CHARS ? null : new BigDecimal(text);
        } catch (NumberFormatException e) {
            number = null;
        }
        if (number == null || !isWritable(number)) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.number"));
        }
        if (field.min() != null && number.compareTo(field.min()) < 0) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.tooSmall", field.min().toPlainString()));
        }
        if (field.max() != null && number.compareTo(field.max()) > 0) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.tooLarge", field.max().toPlainString()));
        }
        return Answer.of(number.toPlainString());
    }

    private static Answer yesNo(Object value) {
        return switch (value.toString().strip().toLowerCase(Locale.ROOT)) {
            case "true", "yes", "có" -> Answer.of("yes");
            case "false", "no", "không" -> Answer.of("no");
            default -> Answer.refused(new LocalizedMessage("workflow.form.value.yesNo"));
        };
    }

    private static Answer choice(InputField field, Object value) {
        String text = value.toString().strip();
        return field.options().contains(text) ? Answer.of(text)
                : Answer.refused(new LocalizedMessage("workflow.form.value.choice"));
    }

    private static Answer date(Object value) {
        try {
            LocalDate date = LocalDate.parse(value.toString().strip());
            if (date.getYear() >= 1 && date.getYear() <= 9999) {
                return Answer.of(date.toString());
            }
        } catch (DateTimeParseException e) {
            // Refused below, like a year no date picker writes.
        }
        return Answer.refused(new LocalizedMessage("workflow.form.value.date"));
    }

    private static Answer link(Object value) {
        String text = value.toString().strip();
        try {
            URI uri = text.length() > MAX_LINK ? null : new URI(text);
            if (uri != null && uri.getHost() != null && uri.getUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                return Answer.of(text);
            }
        } catch (URISyntaxException e) {
            // Refused below, like a link without a host.
        }
        return Answer.refused(new LocalizedMessage("workflow.form.value.link"));
    }

    /** An upload id, alone or as {@code {uploadId, name}}. */
    private static Answer file(Object value) {
        Object id = value instanceof Map<?, ?> file ? file.get("uploadId") : value;
        Object name = value instanceof Map<?, ?> file ? file.get("name") : null;
        try {
            UUID upload = UUID.fromString(String.valueOf(id));
            String shown = name instanceof String text ? fileName(text) : "";
            return new Answer(shown.isEmpty() ? upload.toString() : shown, upload, null);
        } catch (IllegalArgumentException e) {
            return Answer.refused(new LocalizedMessage("workflow.form.value.file"));
        }
    }

    /** The name as it may be shown back: one line, no path separator and nothing unstorable. */
    private static String fileName(String name) {
        StringBuilder shown = new StringBuilder();
        name.codePoints()
                .filter(point -> point != '/' && point != '\\' && !Character.isISOControl(point)
                        && Character.getType(point) != Character.FORMAT
                        && Character.getType(point) != Character.SURROGATE)
                .limit(MAX_FILE_NAME)
                .forEach(shown::appendCodePoint);
        return shown.toString().strip();
    }
}

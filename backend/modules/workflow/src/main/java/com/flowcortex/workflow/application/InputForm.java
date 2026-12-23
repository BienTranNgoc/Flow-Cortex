package com.flowcortex.workflow.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.InputField;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The definition of a workflow's input form: how it is stored, and what a definition may hold. A workflow without
 * fields has no form ({@code null} in storage), never an empty one.
 */
final class InputForm {

    static final int MAX_FIELDS = 30;
    static final int MAX_LABEL = 120;
    static final int MAX_HELP = 300;
    static final int MAX_OPTIONS = 50;
    static final int MAX_OPTION = 200;
    static final int MAX_SHORT_TEXT = 255;
    static final int MAX_LONG_TEXT = 10_000;

    static final String KEY_PATTERN = "[a-z][a-z0-9_]{0,39}";

    private static final Pattern KEY = Pattern.compile(KEY_PATTERN);
    private static final Set<String> TYPES = Set.of(InputField.SHORT_TEXT, InputField.LONG_TEXT, InputField.NUMBER,
            InputField.YES_NO, InputField.CHOICE, InputField.DATE, InputField.LINK, InputField.FILE);
    /** Keeps a limit as it was written: 10 stays {@code 10}, not {@code 1E+1}. */
    private static final ObjectMapper JSON = new ObjectMapper()
            .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true))
            .configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, true)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .setSerializationInclusion(JsonInclude.Include.NON_EMPTY);

    private InputForm() {
    }

    /** The stored form, or null when there are no fields. */
    static String write(List<InputField> fields) {
        if (fields.isEmpty()) {
            return null;
        }
        return tree(fields).toString();
    }

    /** The stored form as a tree, for a snapshot or an exported file. */
    static JsonNode tree(List<InputField> fields) {
        return JSON.valueToTree(fields);
    }

    static List<InputField> read(String stored) {
        if (stored == null) {
            return List.of();
        }
        try {
            return read(JSON.readTree(stored));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a stored input form is not valid JSON", e);
        }
    }

    /** @throws IllegalArgumentException when the tree is not a list of fields */
    static List<InputField> read(JsonNode tree) {
        if (tree == null || tree.isNull() || tree.isMissingNode()) {
            return List.of();
        }
        return List.of(JSON.convertValue(tree, InputField[].class));
    }

    /** The same fields trimmed, with blank texts as null and without the limits their type does not use. */
    static List<InputField> normalized(List<InputField> fields) {
        return fields.stream().map(field -> {
            String type = field.type();
            boolean text = InputField.SHORT_TEXT.equals(type) || InputField.LONG_TEXT.equals(type);
            boolean number = InputField.NUMBER.equals(type);
            return new InputField(strip(field.key()), strip(field.label()), strip(field.help()), type,
                    field.required(), strip(field.defaultValue()), text ? field.maxLength() : null,
                    number ? field.min() : null, number ? field.max() : null,
                    InputField.CHOICE.equals(type) ? field.options().stream().map(String::strip).toList() : List.of());
        }).toList();
    }

    /** What is wrong with a normalized definition, one reason per path ({@code fields[2].key}); empty when sound. */
    static Map<String, LocalizedMessage> faults(List<InputField> fields) {
        if (fields.size() > MAX_FIELDS) {
            return Map.of("fields", new LocalizedMessage("workflow.form.tooManyFields", MAX_FIELDS));
        }
        Map<String, LocalizedMessage> faults = new LinkedHashMap<>();
        Set<String> keys = new HashSet<>();
        for (int index = 0; index < fields.size(); index++) {
            InputField field = fields.get(index);
            String path = "fields[" + index + "].";
            if (field.key() == null || !KEY.matcher(field.key()).matches()) {
                faults.put(path + "key", new LocalizedMessage("workflow.form.key.invalid"));
            } else if (!keys.add(field.key())) {
                faults.put(path + "key", new LocalizedMessage("workflow.form.key.duplicate", field.key()));
            }
            if (field.label() == null || !fits(field.label(), MAX_LABEL)) {
                faults.put(path + "label", new LocalizedMessage("workflow.form.label.invalid", MAX_LABEL));
            }
            if (field.help() != null && !fits(field.help(), MAX_HELP)) {
                faults.put(path + "help", new LocalizedMessage("workflow.form.help.invalid", MAX_HELP));
            }
            if (field.type() == null || !TYPES.contains(field.type())) {
                faults.put(path + "type", new LocalizedMessage("workflow.form.type.invalid"));
                continue;
            }
            limitFault(field).ifPresent(fault -> faults.put(path + fault.name(), fault.reason()));
            if (field.defaultValue() != null && !faults.keySet().stream().anyMatch(key -> key.startsWith(path))) {
                LocalizedMessage reason = field.takesFile()
                        ? new LocalizedMessage("workflow.form.default.file")
                        : InputAnswers.fault(field, field.defaultValue());
                if (reason != null) {
                    faults.put(path + "defaultValue", reason);
                }
            }
        }
        return faults;
    }

    private record LimitFault(String name, LocalizedMessage reason) {
    }

    private static Optional<LimitFault> limitFault(InputField field) {
        int longest = InputField.SHORT_TEXT.equals(field.type()) ? MAX_SHORT_TEXT : MAX_LONG_TEXT;
        if (field.maxLength() != null && (field.maxLength() < 1 || field.maxLength() > longest)) {
            return Optional.of(new LimitFault("maxLength",
                    new LocalizedMessage("workflow.form.maxLength.invalid", longest)));
        }
        if (unbounded(field.min()) || unbounded(field.max())
                || field.min() != null && field.max() != null && field.min().compareTo(field.max()) > 0) {
            return Optional.of(new LimitFault("max", new LocalizedMessage("workflow.form.range.invalid")));
        }
        if (InputField.CHOICE.equals(field.type())) {
            List<String> options = field.options();
            boolean sound = !options.isEmpty() && options.size() <= MAX_OPTIONS
                    && options.stream().allMatch(option -> !option.isEmpty() && fits(option, MAX_OPTION))
                    && new HashSet<>(options).size() == options.size();
            if (!sound) {
                return Optional.of(new LimitFault("options",
                        new LocalizedMessage("workflow.form.options.invalid", MAX_OPTIONS, MAX_OPTION)));
            }
        }
        return Optional.empty();
    }

    private static boolean unbounded(BigDecimal limit) {
        return limit != null && !InputAnswers.isWritable(limit);
    }

    /** One line of storable text of at most {@code max} characters. */
    private static boolean fits(String text, int max) {
        return text.codePointCount(0, text.length()) <= max && !InputAnswers.isUnstorable(text)
                && text.chars().noneMatch(Character::isISOControl);
    }

    private static String strip(String text) {
        if (text == null) {
            return null;
        }
        String stripped = text.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}

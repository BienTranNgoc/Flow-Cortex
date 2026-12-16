package com.flowcortex.workflow.api;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One setting a step type's config takes: its key, kind and the values it allows. A component that does not apply to
 * the kind is {@code null} ({@code choices}, {@code min}, {@code max}, {@code maxLength}, {@code maxItems},
 * {@code closed}) or empty ({@code fields}). The constructor refuses a field that contradicts itself, so a schema
 * that does so stops the backend at startup rather than refusing every save later.
 *
 * @param required the key must be present
 * @param choices the strings a {@link Kind#CHOICE} accepts, in the order they are published
 * @param min lowest value of an {@link Kind#INTEGER} or {@link Kind#NUMBER}, inclusive
 * @param max highest value of an {@link Kind#INTEGER} or {@link Kind#NUMBER}, inclusive
 * @param maxLength longest {@link Kind#TEXT}, counted in Unicode code points
 * @param maxItems most items of a {@link Kind#LIST}, or entries of a {@link Kind#MAP}
 * @param defaultValue the value the executor uses when the key is absent, published only: the check never fills it in
 * @param closed whether an {@link Kind#OBJECT}, or each item of a {@link Kind#LIST} with {@code fields}, refuses keys
 *        it does not declare
 * @param fields the declared keys of an {@link Kind#OBJECT}, or of each item of a {@link Kind#LIST} whose items are
 *        objects
 */
public record ParamField(String key, Kind kind, boolean required, List<String> choices, BigDecimal min,
        BigDecimal max, Integer maxLength, Integer maxItems, Object defaultValue, Boolean closed,
        List<ParamField> fields) {

    /** The JSON shape a field holds; {@link #wire()} is the name published to clients. */
    public enum Kind {
        TEXT, INTEGER, NUMBER, BOOLEAN, CHOICE, LIST, MAP, OBJECT, JSON;

        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** @throws IllegalArgumentException when the field contradicts itself, naming its key */
    public ParamField {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("a param field needs a key");
        }
        if (kind == null) {
            throw new IllegalArgumentException("param field '" + key + "' needs a kind");
        }
        choices = choices == null ? null : List.copyOf(choices);
        fields = fields == null ? List.of() : List.copyOf(fields);
        if (kind == Kind.CHOICE && (choices == null || choices.isEmpty())) {
            throw new IllegalArgumentException("param field '" + key + "' is a choice with no choices");
        }
        if (!fields.isEmpty() && kind != Kind.OBJECT && kind != Kind.LIST) {
            throw new IllegalArgumentException("param field '" + key + "' lists fields but is not an object or list");
        }
        if (kind == Kind.LIST && !fields.isEmpty() && choices != null) {
            throw new IllegalArgumentException("param field '" + key + "' is a list with both item fields and choices");
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new IllegalArgumentException("param field '" + key + "' has min above max");
        }
        requireDistinct(key, fields.stream().map(ParamField::key).toList());
        requireDefaultInside(key, kind, choices, min, max, maxLength, defaultValue);
    }

    public static ParamField text(String key) {
        return of(key, Kind.TEXT);
    }

    public static ParamField integer(String key) {
        return of(key, Kind.INTEGER);
    }

    public static ParamField number(String key) {
        return of(key, Kind.NUMBER);
    }

    public static ParamField bool(String key) {
        return of(key, Kind.BOOLEAN);
    }

    public static ParamField json(String key) {
        return of(key, Kind.JSON);
    }

    public static ParamField map(String key) {
        return of(key, Kind.MAP);
    }

    public static ParamField choice(String key, List<String> choices) {
        return new ParamField(key, Kind.CHOICE, false, choices, null, null, null, null, null, null, List.of());
    }

    /** An object holding {@code fields}; {@code closed} refuses any other key. */
    public static ParamField object(String key, boolean closed, ParamField... fields) {
        return new ParamField(key, Kind.OBJECT, false, null, null, null, null, null, null, closed, List.of(fields));
    }

    /**
     * A list whose items are objects holding {@code fields}; {@code closed} refuses any other key in an item. With no
     * {@code fields} it is a plain list that takes any items.
     */
    public static ParamField list(String key, boolean closed, ParamField... fields) {
        return new ParamField(key, Kind.LIST, false, null, null, null, null, null, null,
                fields.length == 0 ? null : closed, List.of(fields));
    }

    public ParamField asRequired() {
        return new ParamField(key, kind, true, choices, min, max, maxLength, maxItems, defaultValue, closed, fields);
    }

    public ParamField between(long lowest, long highest) {
        return new ParamField(key, kind, required, choices, BigDecimal.valueOf(lowest), BigDecimal.valueOf(highest),
                maxLength, maxItems, defaultValue, closed, fields);
    }

    /** A lower bound with no upper one. */
    public ParamField atLeast(long lowest) {
        return new ParamField(key, kind, required, choices, BigDecimal.valueOf(lowest), max, maxLength, maxItems,
                defaultValue, closed, fields);
    }

    public ParamField withMaxLength(int limit) {
        return new ParamField(key, kind, required, choices, min, max, limit, maxItems, defaultValue, closed, fields);
    }

    public ParamField withMaxItems(int limit) {
        return new ParamField(key, kind, required, choices, min, max, maxLength, limit, defaultValue, closed, fields);
    }

    public ParamField withDefault(Object value) {
        return new ParamField(key, kind, required, choices, min, max, maxLength, maxItems, value, closed, fields);
    }

    private static ParamField of(String key, Kind kind) {
        return new ParamField(key, kind, false, null, null, null, null, null, null, null, List.of());
    }

    static void requireDistinct(String owner, List<String> keys) {
        Set<String> seen = new HashSet<>();
        for (String key : keys) {
            if (!seen.add(key)) {
                throw new IllegalArgumentException("'" + owner + "' declares the key '" + key + "' twice");
            }
        }
    }

    private static void requireDefaultInside(String key, Kind kind, List<String> choices, BigDecimal min,
            BigDecimal max, Integer maxLength, Object value) {
        if (value == null) {
            return;
        }
        String refusal = switch (kind) {
            case CHOICE -> value instanceof String text && choices.contains(text) ? null : "is not one of its choices";
            case TEXT -> value instanceof String text
                    && (maxLength == null || text.codePointCount(0, text.length()) <= maxLength)
                    ? null : "is not text within its length";
            case BOOLEAN -> value instanceof Boolean ? null : "is not true or false";
            case INTEGER, NUMBER -> numericRefusal(kind, min, max, value);
            default -> "is not allowed on this kind";
        };
        if (refusal != null) {
            throw new IllegalArgumentException("param field '" + key + "' has a default that " + refusal);
        }
    }

    private static String numericRefusal(Kind kind, BigDecimal min, BigDecimal max, Object value) {
        if (!(value instanceof Number number)) {
            return "is not a number";
        }
        BigDecimal decimal = new BigDecimal(number.toString());
        if (kind == Kind.INTEGER && decimal.stripTrailingZeros().scale() > 0) {
            return "is not a whole number";
        }
        boolean inside = (min == null || decimal.compareTo(min) >= 0) && (max == null || decimal.compareTo(max) <= 0);
        return inside ? null : "is outside its bounds";
    }
}

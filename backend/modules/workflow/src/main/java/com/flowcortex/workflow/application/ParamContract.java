package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * The param check: a step config judged against its type's {@link StepParamSchema}. A pure function that returns
 * every violation as {@code "<path>: <RULE> <detail>"} (path dotted for a nested field and {@code key[i]} for a list
 * item, detail holding only the declared choices and bounds, never the caller's value). Per object the keys it does
 * not declare come first, then each declared field in order with its first failing rule of {@code REQUIRED},
 * {@code WRONG_TYPE}, {@code NOT_IN_LIST}, {@code OUT_OF_RANGE}, {@code TOO_LONG}, {@code TOO_MANY}; the step's
 * {@code model} and {@code tier} pin keys are skipped at the top level. Defaults are published only and never filled in here.
 */
final class ParamContract {

    private static final int MAX_KEY_ECHO = 40;

    private ParamContract() {
    }

    /**
     * The violations of {@code config} against {@code schema}, in order; empty when the schema is undeclared. A
     * {@code null} or JSON-null config is an empty object.
     */
    static List<String> violations(StepParamSchema schema, JsonNode config) {
        if (!schema.declared()) {
            return List.of();
        }
        JsonNode root = config == null || config.isNull() ? null : config;
        List<String> found = new ArrayList<>();
        if (root != null && !root.isObject()) {
            found.add("config: WRONG_TYPE (object)");
            return found;
        }
        checkObject("", root, schema.closed(), schema.fields(), true, found);
        return found;
    }

    private static void checkObject(String prefix, JsonNode object, boolean closed, List<ParamField> fields,
            boolean topLevel, List<String> found) {
        if (closed && object != null) {
            Set<String> declared = new HashSet<>();
            fields.forEach(field -> declared.add(field.key()));
            Iterator<String> names = object.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                boolean pin = topLevel && StepParamSchema.PIN_KEYS.contains(name);
                if (!declared.contains(name) && !pin) {
                    found.add(prefix + echo(name) + ": UNKNOWN_KEY");
                }
            }
        }
        for (ParamField field : fields) {
            JsonNode value = object == null ? null : object.get(field.key());
            String path = prefix + field.key();
            if (readsAsAbsent(field, value)) {
                if (field.required()) {
                    found.add(path + ": REQUIRED");
                }
                continue;
            }
            check(path, field, value, found);
        }
    }

    /**
     * Whether the reader would see no value: the key is missing, or it holds a JSON null (any kind but {@code json},
     * which takes null as a value), or an empty string on an optional choice, integer or number (a handler reads
     * these as "use the default"). A schema may only loosen what a type's own rule refuses, so these never fail an optional field.
     */
    private static boolean readsAsAbsent(ParamField field, JsonNode value) {
        if (value == null) {
            return true;
        }
        if (value.isNull()) {
            return field.kind() != ParamField.Kind.JSON;
        }
        boolean emptyReadsAsDefault = switch (field.kind()) {
            case CHOICE, INTEGER, NUMBER -> true;
            default -> false;
        };
        return emptyReadsAsDefault && !field.required() && value.isTextual() && value.textValue().isEmpty();
    }

    private static boolean isWhole(JsonNode value) {
        return value.isIntegralNumber() || value.isNumber() && value.decimalValue().stripTrailingZeros().scale() <= 0;
    }

    private static void check(String path, ParamField field, JsonNode value, List<String> found) {
        switch (field.kind()) {
            case TEXT -> checkText(path, field, value, found);
            case INTEGER -> {
                if (isWhole(value)) {
                    checkRange(path, field, value, found);
                } else {
                    found.add(path + ": WRONG_TYPE (integer)");
                }
            }
            case NUMBER -> {
                if (value.isNumber()) {
                    checkRange(path, field, value, found);
                } else {
                    found.add(path + ": WRONG_TYPE (number)");
                }
            }
            case BOOLEAN -> {
                if (!value.isBoolean()) {
                    found.add(path + ": WRONG_TYPE (boolean)");
                }
            }
            case CHOICE -> {
                if (!value.isTextual()) {
                    found.add(path + ": WRONG_TYPE (text)");
                } else if (!field.choices().contains(value.textValue())) {
                    found.add(path + ": NOT_IN_LIST (" + String.join(", ", field.choices()) + ")");
                }
            }
            case LIST -> {
                int before = found.size();
                checkCount(path, field, value, value.isArray(), "list", found);
                if (found.size() == before && !field.fields().isEmpty()) {
                    checkItems(path, field, value, found);
                }
            }
            case MAP -> checkCount(path, field, value, value.isObject(), "map", found);
            case OBJECT -> {
                if (value.isObject()) {
                    checkObject(path + ".", value, Boolean.TRUE.equals(field.closed()), field.fields(), false, found);
                } else {
                    found.add(path + ": WRONG_TYPE (object)");
                }
            }
            default -> {
                // JSON takes any value, including null
            }
        }
    }

    /** Each item of a list that declares item fields is an object checked under {@code <path>[<i>]}. */
    private static void checkItems(String path, ParamField field, JsonNode list, List<String> found) {
        for (int i = 0; i < list.size(); i++) {
            JsonNode item = list.get(i);
            String itemPath = path + "[" + i + "]";
            if (item.isObject()) {
                checkObject(itemPath + ".", item, Boolean.TRUE.equals(field.closed()), field.fields(), false, found);
            } else {
                found.add(itemPath + ": WRONG_TYPE (object)");
            }
        }
    }

    private static void checkText(String path, ParamField field, JsonNode value, List<String> found) {
        if (!value.isTextual()) {
            found.add(path + ": WRONG_TYPE (text)");
            return;
        }
        String text = value.textValue();
        if (field.maxLength() != null && text.codePointCount(0, text.length()) > field.maxLength()) {
            found.add(path + ": TOO_LONG (max " + field.maxLength() + ")");
        }
    }

    private static void checkRange(String path, ParamField field, JsonNode value, List<String> found) {
        BigDecimal number = value.decimalValue();
        boolean below = field.min() != null && number.compareTo(field.min()) < 0;
        boolean above = field.max() != null && number.compareTo(field.max()) > 0;
        if (below || above) {
            found.add(path + ": OUT_OF_RANGE (" + range(field.min(), field.max()) + ")");
        }
    }

    private static String range(BigDecimal min, BigDecimal max) {
        if (min != null && max != null) {
            return plain(min) + ".." + plain(max);
        }
        return min != null ? "at least " + plain(min) : "at most " + plain(max);
    }

    private static void checkCount(String path, ParamField field, JsonNode value, boolean rightShape, String kind,
            List<String> found) {
        if (!rightShape) {
            found.add(path + ": WRONG_TYPE (" + kind + ")");
        } else if (field.maxItems() != null && value.size() > field.maxItems()) {
            found.add(path + ": TOO_MANY (max " + field.maxItems() + ")");
        }
    }

    private static String plain(BigDecimal number) {
        return number.stripTrailingZeros().toPlainString();
    }

    /** A key is the caller's text, so a long one is cut as the module's other rules cut it. */
    private static String echo(String name) {
        return name.length() <= MAX_KEY_ECHO ? name : name.substring(0, MAX_KEY_ECHO) + "...";
    }
}

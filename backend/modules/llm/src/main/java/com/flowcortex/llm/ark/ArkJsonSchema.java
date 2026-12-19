package com.flowcortex.llm.ark;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * Turns the Gemini-dialect response schema the callers write (upper-case type names, {@code nullable},
 * {@code propertyOrdering}) into the JSON Schema an OpenAI-compatible {@code json_schema} format takes.
 * Property names, enum values and every key it does not know are copied as they are.
 */
public final class ArkJsonSchema {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The {@code format} values JSON Schema defines; Gemini's own ({@code enum}, {@code int32}, ...) are dropped. */
    private static final Set<String> JSON_SCHEMA_FORMATS = Set.of("date-time", "date", "time", "duration", "email",
            "idn-email", "hostname", "idn-hostname", "ipv4", "ipv6", "uri", "uri-reference", "iri",
            "iri-reference", "uuid", "uri-template", "json-pointer", "relative-json-pointer", "regex");

    private static final Set<String> DROPPED_KEYS = Set.of("nullable", "propertyOrdering", "property_ordering");

    private static final Set<String> SCHEMA_VALUED_KEYS = Set.of("items", "additionalProperties");

    private static final Set<String> SCHEMA_LIST_KEYS = Set.of("anyOf", "oneOf", "allOf");

    private ArkJsonSchema() {
    }

    public static JsonNode of(JsonNode schema) {
        return convert(schema);
    }

    private static JsonNode convert(JsonNode node) {
        if (node.isArray()) {
            ArrayNode converted = JSON.createArrayNode();
            node.forEach(element -> converted.add(convert(element)));
            return converted;
        }
        if (!node.isObject()) {
            return node;
        }
        boolean nullable = node.path("nullable").asBoolean(false);
        ObjectNode out = JSON.createObjectNode();
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            if (DROPPED_KEYS.contains(key)) {
                continue;
            }
            if ("type".equals(key)) {
                out.set(key, type(value, nullable));
            } else if ("format".equals(key)) {
                if (value.isString() && JSON_SCHEMA_FORMATS.contains(value.asString())) {
                    out.set(key, value);
                }
            } else if ("properties".equals(key) && value.isObject()) {
                ObjectNode properties = out.putObject(key);
                value.properties().forEach(property -> properties.set(property.getKey(), convert(property.getValue())));
            } else if ("enum".equals(key) && nullable && value.isArray()) {
                out.set(key, withNull(value));
            } else if (SCHEMA_VALUED_KEYS.contains(key) || SCHEMA_LIST_KEYS.contains(key)) {
                out.set(key, convert(value));
            } else {
                out.set(key, value);
            }
        }
        return out;
    }

    private static JsonNode type(JsonNode declared, boolean nullable) {
        if (declared.isString()) {
            String name = declared.asString().toLowerCase(Locale.ROOT);
            if (!nullable || "null".equals(name)) {
                return StringNode.valueOf(name);
            }
            ArrayNode both = JSON.createArrayNode();
            both.add(name).add("null");
            return both;
        }
        if (declared.isArray()) {
            ArrayNode names = JSON.createArrayNode();
            boolean hasNull = false;
            for (JsonNode name : declared) {
                if (name.isString()) {
                    String lower = name.asString().toLowerCase(Locale.ROOT);
                    hasNull |= "null".equals(lower);
                    names.add(lower);
                } else {
                    names.add(name);
                }
            }
            if (nullable && !hasNull) {
                names.add("null");
            }
            return names;
        }
        return declared;
    }

    private static JsonNode withNull(JsonNode values) {
        ArrayNode all = JSON.createArrayNode();
        boolean hasNull = false;
        for (JsonNode value : values) {
            hasNull |= value.isNull();
            all.add(value);
        }
        if (!hasNull) {
            all.addNull();
        }
        return all;
    }
}

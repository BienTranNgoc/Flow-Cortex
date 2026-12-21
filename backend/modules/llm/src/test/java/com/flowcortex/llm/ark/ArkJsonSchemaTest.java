package com.flowcortex.llm.ark;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ArkJsonSchemaTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void convertsObjectSchemaPropertiesFormatsEnumsNullableAndDroppedKeys() {
        JsonNode input = JSON.readTree("""
                {
                  "type": "OBJECT",
                  "propertyOrdering": ["id", "tag"],
                  "property_ordering": ["id"],
                  "nullable": false,
                  "description": "root",
                  "properties": {
                    "id": { "type": "STRING", "format": "uuid" },
                    "count": { "type": "INTEGER", "format": "int32" },
                    "badFormat": { "type": "STRING", "format": 123 },
                    "label": { "type": "STRING", "nullable": true },
                    "alreadyNull": { "type": "NULL", "nullable": true },
                    "status": {
                      "type": "STRING",
                      "nullable": true,
                      "enum": ["OPEN", "CLOSED"]
                    },
                    "statusWithNull": {
                      "type": "STRING",
                      "nullable": true,
                      "enum": ["OPEN", null]
                    },
                    "fixedEnum": {
                      "type": "STRING",
                      "enum": ["A", "B"]
                    },
                    "nonArrayEnum": {
                      "type": "STRING",
                      "nullable": true,
                      "enum": "not-an-array"
                    },
                    "itemsList": {
                      "type": "ARRAY",
                      "items": { "type": "NUMBER", "nullable": true }
                    },
                    "extra": {
                      "type": "OBJECT",
                      "additionalProperties": { "type": "BOOLEAN" }
                    },
                    "union": {
                      "anyOf": [
                        { "type": ["STRING", "INTEGER"], "nullable": true },
                        { "type": ["STRING", "NULL", 42], "nullable": true },
                        { "type": ["BOOLEAN"], "nullable": false },
                        { "type": 999 }
                      ]
                    },
                    "oneOfField": {
                      "oneOf": [{ "type": "STRING" }]
                    },
                    "allOfField": {
                      "allOf": [{ "type": "OBJECT", "properties": "not-an-object" }]
                    }
                  },
                  "required": ["id"]
                }
                """);

        JsonNode out = ArkJsonSchema.of(input);

        assertThat(out.get("type").asString()).isEqualTo("object");
        assertThat(out.has("propertyOrdering")).isFalse();
        assertThat(out.has("property_ordering")).isFalse();
        assertThat(out.has("nullable")).isFalse();
        assertThat(out.get("description").asString()).isEqualTo("root");
        assertThat(out.get("required")).isEqualTo(JSON.readTree("[\"id\"]"));

        JsonNode props = out.get("properties");
        assertThat(props.get("id").get("format").asString()).isEqualTo("uuid");
        assertThat(props.get("count").has("format")).isFalse();
        assertThat(props.get("badFormat").has("format")).isFalse();
        assertThat(props.get("label").get("type")).isEqualTo(JSON.readTree("[\"string\", \"null\"]"));
        assertThat(props.get("alreadyNull").get("type").asString()).isEqualTo("null");
        assertThat(props.get("status").get("enum")).isEqualTo(JSON.readTree("[\"OPEN\", \"CLOSED\", null]"));
        assertThat(props.get("statusWithNull").get("enum")).isEqualTo(JSON.readTree("[\"OPEN\", null]"));
        assertThat(props.get("fixedEnum").get("enum")).isEqualTo(JSON.readTree("[\"A\", \"B\"]"));
        assertThat(props.get("nonArrayEnum").get("enum").asString()).isEqualTo("not-an-array");
        assertThat(props.get("itemsList").get("items").get("type")).isEqualTo(JSON.readTree("[\"number\", \"null\"]"));
        assertThat(props.get("extra").get("additionalProperties").get("type").asString()).isEqualTo("boolean");

        JsonNode anyOf = props.get("union").get("anyOf");
        assertThat(anyOf.get(0).get("type")).isEqualTo(JSON.readTree("[\"string\", \"integer\", \"null\"]"));
        assertThat(anyOf.get(1).get("type")).isEqualTo(JSON.readTree("[\"string\", \"null\", 42]"));
        assertThat(anyOf.get(2).get("type")).isEqualTo(JSON.readTree("[\"boolean\"]"));
        assertThat(anyOf.get(3).get("type").asInt()).isEqualTo(999);

        assertThat(props.get("oneOfField").get("oneOf").get(0).get("type").asString()).isEqualTo("string");
        assertThat(props.get("allOfField").get("allOf").get(0).get("properties").asString()).isEqualTo("not-an-object");
    }

    @Test
    void passesThroughPrimitiveNodesAndConvertsTopLevelArrays() {
        JsonNode primitive = JSON.readTree("\"plain\"");
        assertThat(ArkJsonSchema.of(primitive)).isEqualTo(primitive);

        JsonNode array = JSON.readTree("[{\"type\": \"STRING\"}, 5]");
        assertThat(ArkJsonSchema.of(array)).isEqualTo(JSON.readTree("[{\"type\": \"string\"}, 5]"));
    }
}

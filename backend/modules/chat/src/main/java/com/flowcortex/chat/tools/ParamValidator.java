package com.flowcortex.chat.tools;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.networknt.schema.path.NodePath;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Checks the arguments of a model's tool call against the tool's declared parameter schema. The schema is compiled
 * once, when the registry is built, so a schema that cannot be used stops the application at startup.
 * <p>
 * The declared schemas use the model provider's dialect, which spells type names in capitals ({@code OBJECT},
 * {@code STRING}); the compiled copy has them lower-cased, the declaration sent to the model is not touched.
 */
public final class ParamValidator {

    /** One refused argument: where it is (a JSON path such as {@code $.workflowId}) and what is wrong. */
    public record Problem(String path, String message) {
    }

    static final int MAX_PROBLEMS = 10;
    static final int MAX_MESSAGE_CHARS = 200;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Schema META_SCHEMA = REGISTRY.getSchema(
            SchemaLocation.of(SpecificationVersion.DRAFT_2020_12.getDialectId()));

    private final Schema schema;

    private ParamValidator(Schema schema) {
        this.schema = schema;
    }

    /** @throws IllegalArgumentException naming the tool when its schema is not JSON or not a usable JSON Schema */
    public static ParamValidator compile(String toolName, String schemaJson) {
        try {
            JsonNode declared = JSON.readTree(schemaJson);
            if (!declared.isObject()) {
                throw new IllegalArgumentException("chat tool '" + toolName + "' has a schema that is not an object");
            }
            JsonNode usable = lowerCaseTypes(declared);
            List<Error> violations = META_SCHEMA.validate(usable);
            if (!violations.isEmpty()) {
                throw new IllegalArgumentException("chat tool '" + toolName + "' has a schema that is not a valid "
                        + "JSON Schema: " + violations.get(0).getMessage());
            }
            Schema compiled = REGISTRY.getSchema(usable);
            compiled.initializeValidators();
            return new ParamValidator(compiled);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("chat tool '" + toolName + "' has a schema that is not JSON", e);
        } catch (RuntimeException e) {
            if (e instanceof IllegalArgumentException) {
                throw e;
            }
            throw new IllegalArgumentException("chat tool '" + toolName + "' has a schema that cannot be used", e);
        }
    }

    /** At most {@value #MAX_PROBLEMS} problems; empty when the arguments are valid. Blank arguments count as {@code {}}. */
    public List<Problem> validate(String argsJson) {
        JsonNode args;
        try {
            args = argsJson == null || argsJson.isBlank() ? JSON.createObjectNode() : JSON.readTree(argsJson);
        } catch (JacksonException e) {
            return List.of(new Problem("$", "The arguments are not valid JSON."));
        }
        return schema.validate(args).stream().map(ParamValidator::problem).distinct().limit(MAX_PROBLEMS).toList();
    }

    private static Problem problem(Error error) {
        StringBuilder path = new StringBuilder("$");
        NodePath location = error.getInstanceLocation();
        for (int i = 0; i < location.getNameCount(); i++) {
            if (location.getElement(i) instanceof Integer index) {
                path.append('[').append(index).append(']');
            } else {
                path.append('.').append(location.getName(i));
            }
        }
        if ("required".equals(error.getKeyword()) && error.getProperty() != null) {
            path.append('.').append(error.getProperty());
        }
        String message = error.getMessage();
        if (message.length() > MAX_MESSAGE_CHARS) {
            message = message.substring(0, MAX_MESSAGE_CHARS);
        }
        return new Problem(path.toString(), message);
    }

    private static JsonNode lowerCaseTypes(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (Map.Entry<String, JsonNode> field : object.properties()) {
                JsonNode value = field.getValue();
                if ("type".equals(field.getKey()) && value.isString()) {
                    object.put("type", value.asString().toLowerCase(Locale.ROOT));
                } else {
                    lowerCaseTypes(value);
                }
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(ParamValidator::lowerCaseTypes);
        }
        return node;
    }
}

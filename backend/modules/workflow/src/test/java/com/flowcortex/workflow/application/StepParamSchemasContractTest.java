package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Objects;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * {@code contracts/step-param-schemas.json} equals the schemas {@link StepParamSchemas} publishes, in the shape
 * {@code GET /api/v1/step-types} serialises them ({@code declared}, {@code closed}, {@code fields}) plus
 * {@code pinRequired}. The worker test {@code worker/tests/test_step_param_schemas.py} reads the same file, so a
 * schema that drifts from its Python handler fails there. Run with {@code -Dflowcortex.contracts.update=true} to
 * rewrite the file instead of comparing.
 */
class StepParamSchemasContractTest {

    private static final String FILE = "step-param-schemas.json";
    private static final String REGENERATE = "./gradlew :modules:workflow:test --tests '*StepParamSchemasContractTest*'"
            + " -Dflowcortex.contracts.update=true (from backend/)";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void theSnapshotEqualsThePublishedSchemas() throws IOException {
        Path file = Path.of(Objects.requireNonNull(System.getProperty("flowcortex.contracts.dir"),
                "system property flowcortex.contracts.dir is not set (see modules/workflow/build.gradle.kts)"), FILE);
        String expected = render(snapshot());
        if (Boolean.getBoolean("flowcortex.contracts.update")) {
            Files.writeString(file, expected, StandardCharsets.UTF_8);
            return;
        }
        assertThat(file).as("%s does not exist; regenerate it with %s", FILE, REGENERATE).exists();
        String actual = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        if (!actual.equals(expected)) {
            fail("contracts/%s differs from the published schemas: %s. Regenerate it with %s", FILE,
                    firstDifference(JSON.readTree(actual), JSON.readTree(expected)), REGENERATE);
        }
    }

    @Test
    void theSnapshotHoldsEveryOfThe39TypesInNaturalOrder() {
        JsonNode snapshot = snapshot();
        Iterator<String> names = snapshot.fieldNames();
        TreeSet<String> sorted = new TreeSet<>();
        names.forEachRemaining(sorted::add);

        assertThat(sorted).containsExactlyInAnyOrderElementsOf(StepParamSchemasTest.ALL_TYPES);
        assertThat(snapshot.get("image.gen").get("pinRequired").asBoolean()).isTrue();
        assertThat(snapshot.get("llm.text").get("pinRequired").asBoolean()).isFalse();
    }

    private static JsonNode snapshot() {
        ObjectNode types = JSON.createObjectNode();
        for (String type : new TreeSet<>(StepParamSchemasTest.ALL_TYPES)) {
            StepParamSchema schema = StepParamSchemas.schemaOf(type);
            ObjectNode entry = types.putObject(type);
            entry.put("declared", schema.declared());
            entry.put("closed", schema.closed());
            entry.set("fields", fields(schema.fields()));
            entry.put("pinRequired", StepTypesView.PIN_REQUIRED_TYPES.contains(type));
        }
        return types;
    }

    private static ArrayNode fields(Iterable<ParamField> fields) {
        ArrayNode out = JSON.createArrayNode();
        for (ParamField field : fields) {
            ObjectNode node = out.addObject();
            node.put("key", field.key());
            node.put("kind", field.kind().wire());
            node.put("required", field.required());
            if (field.choices() == null) {
                node.putNull("choices");
            } else {
                ArrayNode choices = node.putArray("choices");
                field.choices().forEach(choices::add);
            }
            number(node, "min", field.min());
            number(node, "max", field.max());
            node.put("maxLength", field.maxLength());
            node.put("maxItems", field.maxItems());
            node.set("default", JSON.valueToTree(field.defaultValue()));
            node.put("closed", field.closed());
            node.set("fields", fields(field.fields()));
        }
        return out;
    }

    /** A whole bound is written as an integer ({@code 1}), a fraction as it is ({@code 0.5}), so the file stays stable. */
    private static void number(ObjectNode node, String name, BigDecimal value) {
        if (value == null) {
            node.putNull(name);
        } else if (value.stripTrailingZeros().scale() <= 0) {
            node.put(name, value.longValue());
        } else {
            node.put(name, value.stripTrailingZeros());
        }
    }

    /** The snapshot is {@code {"version":1,"types":{...}}}, pretty-printed with a final newline. */
    private static String render(JsonNode types) {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", 1);
        root.set("types", types);
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root).replace("\r\n", "\n") + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String firstDifference(JsonNode actual, JsonNode expected) {
        JsonNode actualTypes = actual.get("types");
        JsonNode expectedTypes = expected.get("types");
        TreeSet<String> names = new TreeSet<>();
        actualTypes.fieldNames().forEachRemaining(names::add);
        expectedTypes.fieldNames().forEachRemaining(names::add);
        for (String name : names) {
            if (!Objects.equals(actualTypes.get(name), expectedTypes.get(name))) {
                return "type '" + name + "' is " + (actualTypes.has(name) ? "" : "missing from the file and ")
                        + "published as " + expectedTypes.get(name) + " but the file has " + actualTypes.get(name);
            }
        }
        return "the files differ only in formatting";
    }
}

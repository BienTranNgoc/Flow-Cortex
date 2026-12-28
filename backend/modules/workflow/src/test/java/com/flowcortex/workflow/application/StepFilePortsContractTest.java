package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.media.api.MediaJobs;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * {@code contracts/step-file-ports.json} equals the {@code files} object {@link StepTypesView} publishes for every
 * step type, in the wire shape of {@code GET /api/v1/step-types}. The worker test
 * {@code worker/tests/test_step_file_ports.py} reads the same file, so a slot that drifts from its Python handler
 * fails there. Run with {@code -Dflowcortex.contracts.update=true} to rewrite the file instead of comparing.
 */
class StepFilePortsContractTest {

    private static final String FILE = "step-file-ports.json";
    private static final String REGENERATE = "./gradlew :modules:workflow:test --tests '*StepFilePortsContractTest*'"
            + " -Dflowcortex.contracts.update=true (from backend/)";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void theSnapshotEqualsThePublishedFilePorts() throws IOException {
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
            fail("contracts/%s differs from the published file ports: %s. Regenerate it with %s", FILE,
                    firstDifference(JSON.readTree(actual), JSON.readTree(expected)), REGENERATE);
        }
    }

    @Test
    void theSnapshotHoldsEveryTypeAndTheDeclaredOutputsOfStepFileOutputsAgree() {
        JsonNode types = snapshot();
        Set<String> names = new TreeSet<>();
        types.fieldNames().forEachRemaining(names::add);

        assertThat(names).containsExactlyInAnyOrderElementsOf(StepParamSchemasTest.ALL_TYPES);
        StepFileOutputs.all().forEach((type, files) -> {
            if (StepTypesView.SYSTEM_ONLY.contains(type)) {
                return;
            }
            Set<String> published = new TreeSet<>();
            types.get(type).get("outputs").forEach(output -> published.add(output.get("name").asText()));
            assertThat(published).as("outputs of %s", type).isEqualTo(files);
        });
    }

    private static JsonNode snapshot() {
        StepExecutorRegistry registry = new StepExecutorRegistry(Mockito.mock(MediaJobs.class), Clock.systemUTC());
        Set<String> sources = new HashSet<>(registry.remoteTypes());
        sources.addAll(registry.ingestTypes());
        ObjectNode types = JSON.createObjectNode();
        for (String type : new TreeSet<>(StepParamSchemasTest.ALL_TYPES)) {
            StepTypesView.Files files = StepTypesView.filesOf(type, sources);
            ObjectNode entry = types.putObject(type);
            if (files.inputs() == null) {
                entry.putNull("inputs");
            } else {
                ArrayNode inputs = entry.putArray("inputs");
                for (StepTypesView.FileSlot slot : files.inputs()) {
                    ObjectNode node = inputs.addObject();
                    node.put("key", slot.key());
                    node.put("numbered", slot.numbered());
                    node.put("min", slot.min());
                    node.put("max", slot.max());
                    node.put("required", slot.required());
                    ArrayNode kinds = node.putArray("kinds");
                    slot.kinds().forEach(kinds::add);
                    node.put("runUpload", slot.runUpload());
                }
            }
            if (files.outputs() == null) {
                entry.putNull("outputs");
            } else {
                ArrayNode outputs = entry.putArray("outputs");
                for (StepTypesView.FileOutput output : files.outputs()) {
                    ObjectNode node = outputs.addObject();
                    node.put("name", output.name());
                    node.put("kind", output.kind());
                }
            }
            entry.put("source", files.source());
            entry.put("remoteSourcesOnly", files.remoteSourcesOnly());
        }
        return types;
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

package com.flowcortex.workflow.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** The Product Video length limits the backend uses are the ones the worker renders with. */
class ProductVideoDurationLimitTest {

    @Test
    void theVideoLengthLimitsMatchTheSharedContract() throws IOException {
        JsonNode limits = readLimits();

        assertThat(intLimit(limits, "productVideoMinDurationSeconds"))
                .as("productVideoMinDurationSeconds in contracts/limits.json")
                .isEqualTo(ProductVideoWorkflow.MIN_VIDEO_SECONDS);
        assertThat(intLimit(limits, "productVideoMaxSpeechSeconds"))
                .as("productVideoMaxSpeechSeconds in contracts/limits.json")
                .isEqualTo(ProductVideoWorkflow.MAX_SPEECH_SECONDS);

        JsonNode stretch = limits.get("productVideoMaxClipStretch");
        assertThat(stretch).as("productVideoMaxClipStretch in contracts/limits.json").isNotNull();
        assertThat(stretch.isNumber()).as("productVideoMaxClipStretch is a number").isTrue();
    }

    private static int intLimit(JsonNode limits, String key) {
        JsonNode value = limits.get(key);
        assertThat(value).as(key + " in contracts/limits.json").isNotNull();
        assertThat(value.isInt()).as(key + " is an integer").isTrue();
        return value.intValue();
    }

    private static JsonNode readLimits() throws IOException {
        String dir = Objects.requireNonNull(System.getProperty("flowcortex.contracts.dir"),
                "system property flowcortex.contracts.dir is not set (see modules/workflow/build.gradle.kts)");
        try (InputStream in = Files.newInputStream(Path.of(dir, "limits.json"))) {
            return new ObjectMapper().readTree(in);
        }
    }
}

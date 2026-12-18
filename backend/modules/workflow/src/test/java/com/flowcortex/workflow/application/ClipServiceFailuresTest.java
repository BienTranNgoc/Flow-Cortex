package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ClipServiceFailuresTest {

    private static JsonNode contractCodes() throws IOException {
        String dir = Objects.requireNonNull(System.getProperty("flowcortex.contracts.dir"),
                "system property flowcortex.contracts.dir is not set (see modules/workflow/build.gradle.kts)");
        return JsonMapper.builder().build()
                .readTree(Files.readString(Path.of(dir, "step-failure-taxonomy.json"))).path("codes");
    }

    private static Set<String> codesWithSource(JsonNode codes, String source) {
        Set<String> found = new TreeSet<>();
        for (String code : codes.propertyNames()) {
            if (source.equals(codes.path(code).path("source").asString())) {
                found.add(code);
            }
        }
        return found;
    }

    @Test
    void everyProviderSourceCodeOfTheContractIsAServiceFailure() throws IOException {
        Set<String> missing = codesWithSource(contractCodes(), "provider");
        missing.removeAll(ClipServiceFailures.CODES);
        assertThat(missing).isEmpty();
    }

    @Test
    void noUserSourceCodeIsAServiceFailure() throws IOException {
        Set<String> user = codesWithSource(contractCodes(), "user");
        assertThat(ClipServiceFailures.CODES).doesNotContainAnyElementsOf(user);
    }

    @Test
    void theTimeoutAndBusyCodesAreServiceFailuresAndExistInTheContract() throws IOException {
        Set<String> extras = Set.of("provider_timeout", "provider_busy", "run_timeout", "queue_timeout", "lease_expired");
        assertThat(ClipServiceFailures.CODES).containsAll(extras);
        Set<String> known = new TreeSet<>();
        contractCodes().propertyNames().forEach(known::add);
        assertThat(known).containsAll(extras);
    }

    @Test
    void noCapacityIsAServiceFailureOfTheProviderSourceInTheProviderErrorCategory() throws IOException {
        assertThat(ClipServiceFailures.CODES).contains("provider_no_capacity");
        JsonNode row = contractCodes().path("provider_no_capacity");
        assertThat(row.path("category").asString()).isEqualTo("provider_error");
        assertThat(row.path("source").asString()).isEqualTo("provider");
    }

    @Test
    void aContentRefusalCodeIsNotSpecial() {
        assertThat(ClipServiceFailures.CODES).doesNotContain("input_rejected", "INSUFFICIENT_CREDITS");
    }
}

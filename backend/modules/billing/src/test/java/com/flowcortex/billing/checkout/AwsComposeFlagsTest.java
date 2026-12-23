package com.flowcortex.billing.checkout;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** The deployed stack never takes checkout or the test gateway from the host's {@code .env}. */
class AwsComposeFlagsTest {

    @Test
    void theDeployedStackPinsCheckoutAndTheTestGatewayOff() throws IOException {
        String contracts = Objects.requireNonNull(System.getProperty("flowcortex.contracts.dir"));
        String file = Files.readString(Path.of(contracts).getParent().resolve("compose.aws.yaml"))
                .replace("!override", "");

        Map<String, Map<String, Map<String, Map<String, Object>>>> compose = new Yaml().load(file);

        assertThat(compose.get("services").get("backend").get("environment"))
                .containsEntry("FLOWCORTEX_BILLING_CHECKOUT_ENABLED", "false")
                .containsEntry("FLOWCORTEX_BILLING_TEST_GATEWAY_ENABLED", "false");
    }
}

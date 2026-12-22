package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.FlowCortexApplication;
import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.billing.testgateway.TestGateway;
import com.flowcortex.user.api.UserView;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** The defaults: no checkout, no test gateway, and neither can be switched on in production. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class TopupCheckoutSwitchedOffIT extends AbstractWorkflowHttpIT {

    private static final String PACKAGE = "a1000000-0000-4000-8000-000000000001";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectProvider<TestGateway> gateway;

    @Test
    void checkoutAnswers503AndTheTestGatewayDoesNotExist() {
        UserView member = newUser("checkout-off");
        String token = loginAs(member);

        ResponseEntity<JsonNode> opened = post("/api/v1/billing/checkout/topups", token,
                Map.of("packageId", PACKAGE, "idempotencyKey", UUID.randomUUID()), JsonNode.class);
        ResponseEntity<JsonNode> answered = post("/api/v1/billing/test-gateway/orders/fc_" + "0".repeat(32)
                + "/answer", token, Map.of("choice", "PAY"), JsonNode.class);
        JsonNode features = get("/api/v1/features", null, JsonNode.class).getBody();

        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(answered.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(gateway.getIfAvailable()).isNull();
        assertThat(features.get("checkout").asBoolean()).isFalse();
        assertThat(features.get("testPayments").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_transaction WHERE user_id = ?", Long.class,
                member.id())).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "default"})
    void aProductionProfileRefusesToStartWithTheTestGatewayOn(String profile) {
        assertThatThrownBy(() -> start(profile, "--flowcortex.billing.test-gateway.enabled=true"))
                .hasStackTraceContaining("flowcortex.billing.test-gateway.enabled adds credit for no money");
    }

    @Test
    void checkoutWithoutAGatewayRefusesToStart() {
        assertThatThrownBy(() -> start("prod", "--flowcortex.credits.enabled=true",
                "--flowcortex.billing.checkout.enabled=true"))
                .hasStackTraceContaining("flowcortex.billing.checkout.enabled has no gateway to pay at");
    }

    private static void start(String profile, String... arguments) {
        String[] containers = {
                "--server.port=0",
                "--management.server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.rabbitmq.host=" + RABBIT.getHost(),
                "--spring.rabbitmq.port=" + RABBIT.getAmqpPort(),
                "--flowcortex.media.s3.endpoint=" + internalEndpoint(),
                "--flowcortex.media.s3.public-endpoint=" + publicEndpoint(),
                "--flowcortex.media.s3.access-key=" + SILO.getUserName(),
                "--flowcortex.media.s3.secret-key=" + SILO.getPassword(),
                "--flowcortex.auth.totp.keys.k1=" + TOTP_TEST_KEY};
        new SpringApplicationBuilder(FlowCortexApplication.class).profiles(profile)
                .run(Stream.concat(Arrays.stream(containers), Arrays.stream(arguments)).toArray(String[]::new))
                .close();
    }
}

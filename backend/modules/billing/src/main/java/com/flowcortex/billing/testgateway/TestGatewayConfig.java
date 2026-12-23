package com.flowcortex.billing.testgateway;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * Registers the test gateway only when {@code flowcortex.billing.test-gateway.enabled} is true, and refuses to
 * start with it on in production, where anyone could give themselves credit.
 */
@Configuration(proxyBeanMethods = false)
class TestGatewayConfig {

    /** Compose runs a deployment with the {@code default} profile, so no named profile counts as production. */
    private static final Set<String> NON_PRODUCTION = Set.of("dev", "test", "staging");

    @Bean
    @ConditionalOnProperty(name = "flowcortex.billing.test-gateway.enabled", havingValue = "true")
    TestGateway testGateway(Environment environment, NamedParameterJdbcTemplate jdbc, Clock clock) {
        requireNonProduction(environment.getActiveProfiles());
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return new TestGateway(new TestGatewayBook(jdbc), HexFormat.of().formatHex(key), clock);
    }

    static void requireNonProduction(String... activeProfiles) {
        List<String> profiles = Arrays.asList(activeProfiles);
        if (profiles.stream().noneMatch(NON_PRODUCTION::contains)
                || profiles.stream().anyMatch(profile -> profile.startsWith("prod"))) {
            throw new IllegalStateException("flowcortex.billing.test-gateway.enabled adds credit for no money, so it"
                    + " starts only with one of the profiles " + NON_PRODUCTION.stream().sorted().toList()
                    + " and never in production; active profiles: " + profiles);
        }
    }
}

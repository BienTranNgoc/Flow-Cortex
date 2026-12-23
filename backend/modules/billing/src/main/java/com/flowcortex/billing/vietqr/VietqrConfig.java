package com.flowcortex.billing.vietqr;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Registers the simulated provider only when the switch is on, and only in a {@code dev} deployment: there
 * any member can mark their own order paid. Its presence is what every top-up route asks about.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VietqrProperties.class)
class VietqrConfig {

    @Bean
    @ConditionalOnProperty(name = "flowcortex.billing.vietqr-simulation.enabled", havingValue = "true")
    VietqrSimulatedProvider vietqrSimulatedProvider(VietqrProperties properties, Environment environment,
            VietqrOrderRepository orders, Clock clock) {
        List<String> problems = new ArrayList<>();
        if (!environment.acceptsProfiles(Profiles.of("dev"))) {
            problems.add("FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED may be true only with the dev profile active");
        }
        if (properties.orderLifetime().isZero() || properties.orderLifetime().isNegative()) {
            problems.add("FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME must be positive");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("The VietQR simulation is enabled but cannot run:\n - "
                    + String.join("\n - ", problems));
        }
        return new VietqrSimulatedProvider(orders, clock);
    }
}

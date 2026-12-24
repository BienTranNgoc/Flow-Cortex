package com.flowcortex.billing.vietqr;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the simulated provider only when the switch is on. {@link SimulatedPaymentAccess} says who may pay
 * with it: that member marks their own order paid.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VietqrProperties.class)
class VietqrConfig {

    @Bean
    @ConditionalOnProperty(name = "flowcortex.billing.vietqr-simulation.enabled", havingValue = "true")
    VietqrSimulatedProvider vietqrSimulatedProvider(VietqrProperties properties, VietqrOrderRepository orders,
            Clock clock) {
        if (properties.orderLifetime().isZero() || properties.orderLifetime().isNegative()) {
            throw new IllegalStateException("The VietQR simulation is enabled but cannot run: "
                    + "FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME must be positive");
        }
        return new VietqrSimulatedProvider(orders, clock);
    }
}

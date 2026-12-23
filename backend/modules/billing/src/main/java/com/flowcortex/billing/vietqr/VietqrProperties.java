package com.flowcortex.billing.vietqr;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code flowcortex.billing.vietqr-simulation.*}: a pretend VietQR bank transfer for development, off unless
 * {@code enabled}.
 *
 * @param orderLifetime how long an order stays open
 */
@ConfigurationProperties("flowcortex.billing.vietqr-simulation")
record VietqrProperties(boolean enabled, Duration orderLifetime) {

    VietqrProperties {
        orderLifetime = orderLifetime == null ? Duration.ofMinutes(15) : orderLifetime;
    }
}

package com.flowcortex.billing.checkout;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code flowcortex.billing.checkout.*}: whether members may open orders, and how long an order waits for its
 * payment (5 minutes to 24 hours, 15 minutes by default).
 */
@ConfigurationProperties("flowcortex.billing.checkout")
public record CheckoutProperties(boolean enabled, Duration orderTtl) {

    private static final Duration SHORTEST = Duration.ofMinutes(5);
    private static final Duration LONGEST = Duration.ofHours(24);

    public CheckoutProperties {
        orderTtl = orderTtl == null ? Duration.ofMinutes(15) : orderTtl;
        if (orderTtl.compareTo(SHORTEST) < 0 || orderTtl.compareTo(LONGEST) > 0) {
            throw new IllegalArgumentException(
                    "flowcortex.billing.checkout.order-ttl must be from 5 minutes to 24 hours: " + orderTtl);
        }
    }
}

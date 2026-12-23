package com.flowcortex.credit.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Bound from {@code flowcortex.credits.*}. Off: no balance check at start, no charge or refund, and
 * the credit endpoints answer 503. Prices come from {@code rate_card} whatever the switch says.
 * {@code adjustmentLimit} is the most credit an admin may add or remove in one action.
 */
@ConfigurationProperties("flowcortex.credits")
record CreditProperties(boolean enabled, @DefaultValue("10000") long adjustmentLimit) {

    CreditProperties {
        if (adjustmentLimit <= 0) {
            throw new IllegalArgumentException("flowcortex.credits.adjustment-limit must be positive");
        }
    }
}

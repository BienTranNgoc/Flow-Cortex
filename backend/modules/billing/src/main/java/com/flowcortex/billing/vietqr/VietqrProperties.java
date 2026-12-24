package com.flowcortex.billing.vietqr;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code flowcortex.billing.vietqr-simulation.*}: a pretend VietQR bank transfer, off unless {@code enabled}.
 *
 * @param orderLifetime how long an order stays open
 * @param allowedEmails the members who may pay outside the {@code dev} profile; empty for nobody
 */
@ConfigurationProperties("flowcortex.billing.vietqr-simulation")
record VietqrProperties(boolean enabled, Duration orderLifetime, List<String> allowedEmails) {

    VietqrProperties {
        orderLifetime = orderLifetime == null ? Duration.ofMinutes(15) : orderLifetime;
        allowedEmails = allowedEmails == null ? List.of()
                : allowedEmails.stream().map(VietqrProperties::normalised).filter(email -> !email.isEmpty()).toList();
    }

    static String normalised(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}

package com.flowcortex.workflow.application;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.workflow.delivery.*}; read at startup.
 *
 * @param emailDailyLimit the most mails the steps of one member's runs send in any 24 hours
 */
@Validated
@ConfigurationProperties("flowcortex.workflow.delivery")
record DeliveryProperties(@DefaultValue("false") boolean telegramEnabled,
        @DefaultValue("false") boolean emailEnabled, @DefaultValue("false") boolean slackEnabled,
        @DefaultValue("20") @Positive int emailDailyLimit) {
}

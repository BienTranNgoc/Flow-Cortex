package com.flowcortex.connector.application.slack;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code flowcortex.connectors.slack}: the on/off switch (default off) and the read timeout of a post. */
@ConfigurationProperties("flowcortex.connectors.slack")
public record SlackProperties(boolean enabled, Duration sendTimeout) {

    public SlackProperties {
        sendTimeout = sendTimeout == null ? Duration.ofSeconds(15) : sendTimeout;
    }
}

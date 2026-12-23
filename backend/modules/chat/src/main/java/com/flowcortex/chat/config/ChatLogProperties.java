package com.flowcortex.chat.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bound from {@code flowcortex.chat.admin-log.*}. Off unless the server sets it; read once at startup. */
@ConfigurationProperties("flowcortex.chat.admin-log")
public record ChatLogProperties(boolean enabled) {
}

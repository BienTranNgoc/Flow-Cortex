package com.flowcortex.connector.application.slack;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** One post to a Slack incoming webhook. */
public interface SlackWebhookApi {

    /** Slack's HTTP status, a redirect's included, and its {@code Retry-After}, which may be {@code null}. */
    record Reply(int status, Duration retryAfter) {
    }

    /**
     * Posts {@code payload} as JSON; a redirect is an answer and is never followed.
     *
     * @throws com.flowcortex.connector.api.ConnectorException {@code UPSTREAM_UNAVAILABLE} when no answer arrived,
     *         retryable only when nothing was written
     */
    Reply post(URI webhook, Map<String, Object> payload);
}

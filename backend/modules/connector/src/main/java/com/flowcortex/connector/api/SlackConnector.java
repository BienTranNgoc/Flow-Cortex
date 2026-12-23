package com.flowcortex.connector.api;

import java.util.UUID;

/** Server-side access to the Slack incoming webhook a member saved, for workflow steps. */
public interface SlackConnector {

    /** The most characters of one message, before the characters Slack reads as markup are escaped. */
    int MAX_TEXT = 4_000;

    /** Whether the Slack connector is switched on for this server. */
    boolean available();

    /**
     * Returns when {@code memberId} has a usable webhook of their own; calls nobody.
     *
     * @throws ConnectorException the refusal {@link #send} would give before calling Slack
     */
    void requireReady(UUID memberId);

    /**
     * Posts {@code text} as plain text to the channel of the member's own webhook. Slack reads no markup, mention or
     * link in it.
     *
     * @param memberId the owner of the run, never a caller-chosen id
     * @throws ConnectorException for every failure; a request is never sent twice and the webhook address never
     *         reaches the exception. {@code UPSTREAM_UNAVAILABLE} that is not retryable means Slack did not say
     *         whether it posted the message
     */
    void send(UUID memberId, String text);
}

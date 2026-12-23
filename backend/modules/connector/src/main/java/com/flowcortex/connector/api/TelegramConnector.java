package com.flowcortex.connector.api;

import java.util.UUID;

/** Server-side access to a member's Telegram bot, for workflow steps and other modules. */
public interface TelegramConnector {

    /** Whether the Telegram connector is switched on for this server. */
    boolean available();

    /**
     * Returns when {@code memberId} has a usable bot of their own and a default chat; calls nobody.
     *
     * @throws ConnectorException the refusal {@link #send} to the default chat would give before calling Telegram
     */
    void requireReady(UUID memberId);

    /**
     * Posts the message through the member's bot. {@code memberId} is the owner of the run, never a
     * caller-chosen id: the member's own token is used and nobody else's.
     *
     * @throws ConnectorException for every failure, with a reason and whether a retry may succeed; a request
     *         is never sent twice, and no token reaches the exception. {@code UPSTREAM_UNAVAILABLE} that is not
     *         retryable means Telegram did not say whether it posted the message
     */
    TelegramDelivery send(UUID memberId, TelegramMessage message);
}

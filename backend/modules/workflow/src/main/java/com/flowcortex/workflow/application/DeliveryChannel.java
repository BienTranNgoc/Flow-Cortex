package com.flowcortex.workflow.application;

import java.util.UUID;

/**
 * One way a delivery step reaches the run's owner. A channel only ever writes to a destination that owner set up for
 * themselves, so no method takes a recipient.
 */
interface DeliveryChannel {

    /** The stored file a message carries. */
    record Attachment(String fileName, String mime, byte[] bytes) {
    }

    /** The message as the steps produced it: {@code text} is not escaped yet; {@code subject} and {@code file} may be null. */
    record Message(UUID ownerId, UUID workflowId, UUID runId, String subject, String text, Attachment file) {
    }

    /** Nobody knows whether the message arrived: it was handed over and no clear answer came back. */
    final class UnclearException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        UnclearException(Throwable cause) {
            super("The channel did not say whether it delivered the message", cause);
        }
    }

    /** The {@code channel} of a ledger row; the step type is {@code <name>.deliver}. */
    String name();

    boolean enabled();

    /** The most messages to one member in 24 hours, 0 for no limit. */
    int dailyLimit();

    /**
     * Returns when {@code ownerId} has a usable destination of their own; sends nothing.
     *
     * @throws StepFailedException naming what is missing
     */
    void requireReady(UUID ownerId);

    /**
     * Sends the message once.
     *
     * @return whether the text had to be shortened
     * @throws StepFailedException when the message was certainly not delivered
     * @throws UnclearException when it may have been
     */
    boolean send(Message message);
}

package com.flowcortex.chat.tools;

import com.flowcortex.chat.cards.Attachment;
import java.util.List;
import java.util.UUID;

/**
 * Who a tool call acts for: the member, the conversation, the latest images the member attached in it, what the
 * member wrote in the prompt window (oldest first) and the turn the call runs in.
 */
public record ToolContext(UUID ownerId, UUID conversationId, List<Attachment> attachments, List<String> memberTexts,
        ScriptTurn turn) {

    /** The running turn as a slow tool sees it. */
    public interface ScriptTurn {

        /** The answer row the turn is filling. */
        UUID answerId();

        /** Stopped, past its deadline or deleted; cheap enough to poll. */
        boolean stopped();

        /** {@link #stopped()}, reading the stop flag now. */
        boolean stoppedNow();

        /** Tells the member that a script is being written, or that it no longer is. */
        void writing(boolean active);
    }

    private static final ScriptTurn NO_TURN = new ScriptTurn() {
        @Override
        public UUID answerId() {
            return null;
        }

        @Override
        public boolean stopped() {
            return false;
        }

        @Override
        public boolean stoppedNow() {
            return false;
        }

        @Override
        public void writing(boolean active) {
        }
    };

    public ToolContext {
        attachments = List.copyOf(attachments);
        memberTexts = List.copyOf(memberTexts);
    }

    public ToolContext(UUID ownerId, UUID conversationId, List<Attachment> attachments) {
        this(ownerId, conversationId, attachments, List.of(), NO_TURN);
    }
}

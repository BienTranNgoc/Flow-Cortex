package com.flowcortex.chat.tools;

/** What a tool hands back to the model, as JSON text, and whether the call put a confirm card in the thread. */
public record ToolResult(String json, boolean cardProposed, Ending ending) {

    /** Whether the call ends the turn without another request to the model. */
    public enum Ending {
        NONE,
        /** No script could be written; the turn fails. */
        DRAFT_FAILED,
        /** The turn was stopped, timed out or deleted while the call ran. */
        STOPPED
    }

    public ToolResult(String json, boolean cardProposed) {
        this(json, cardProposed, Ending.NONE);
    }
}

package com.flowcortex.chat.personal;

import java.util.Locale;

/** Where a member stands with Nodi; {@code NEUTRAL} means it could not be told and nothing is said about it. */
public enum Stage {
    NEW, ACTIVATING, RETURNING, NEUTRAL;

    /** The lower-case name stored on the conversation and sent to clients. */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}

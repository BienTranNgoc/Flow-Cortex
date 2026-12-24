package com.flowcortex.workflow.api;

import java.util.UUID;

/** The Ad Video workflow, seeded by a migration under this fixed id. */
public final class AdVideoWorkflow {

    public static final UUID ID = UUID.fromString("9aa35334-b672-4b6c-93e8-1a4c2cc14301");

    public static final UUID MC_ID = UUID.fromString("9aa35334-b672-4b6c-93e8-1a4c2cc14302");

    public static final UUID FILM_ID = UUID.fromString("9aa35334-b672-4b6c-93e8-1a4c2cc14303");

    public static boolean isAdVideo(UUID workflowId) {
        return ID.equals(workflowId) || startsOnOwnPageOnly(workflowId);
    }

    /** The templates whose form asks for more than a chat card holds. */
    public static boolean startsOnOwnPageOnly(UUID workflowId) {
        return MC_ID.equals(workflowId) || FILM_ID.equals(workflowId);
    }

    /** Length of the rendered video; speech longer than this would be cut off. Mirrors
     * {@code adVideoDurationSeconds} in contracts/limits.json. */
    public static final int VIDEO_DURATION_SECONDS = 10;

    private AdVideoWorkflow() {
    }
}

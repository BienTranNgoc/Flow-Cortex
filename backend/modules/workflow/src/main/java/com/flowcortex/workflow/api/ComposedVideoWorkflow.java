package com.flowcortex.workflow.api;

import java.util.UUID;

/** The system workflow every composed video is a run of, seeded by a migration under this fixed id. */
public final class ComposedVideoWorkflow {

    public static final UUID ID = UUID.fromString("7c3d1f9e-5b2a-4e8c-9a41-6d0f2b8e3001");

    private ComposedVideoWorkflow() {
    }
}

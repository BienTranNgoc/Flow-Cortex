package com.flowcortex.workflow.api;

import java.util.UUID;

/** The system workflow every run of a film item is a run of, seeded by a migration under this fixed id. */
public final class FilmWorkflow {

    public static final UUID ID = UUID.fromString("b41e6a2c-8d57-4f19-a3c6-52f0d7e9b001");

    private FilmWorkflow() {
    }
}

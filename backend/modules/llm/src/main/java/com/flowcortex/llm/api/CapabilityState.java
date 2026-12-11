package com.flowcortex.llm.api;

/** A capability's state as the in-memory catalog snapshot reads it. */
public enum CapabilityState {

    /** The capability row exists and is switched on. */
    ON,

    /** The capability row exists and is switched off. */
    OFF,

    /** The snapshot is loaded and holds no row for the capability. */
    UNKNOWN,

    /** The snapshot has not loaded yet, so nothing is known. */
    UNPRIMED
}

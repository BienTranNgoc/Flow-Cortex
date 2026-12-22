package com.flowcortex.space.api;

/** What a member may do in a space; the policy grants each role a set of these. */
public enum SpaceAction {
    SPACE_READ,
    ENTITY_READ,
    ENTITY_WRITE,
    ASSET_WRITE
}

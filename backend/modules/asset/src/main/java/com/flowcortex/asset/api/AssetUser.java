package com.flowcortex.asset.api;

import java.util.UUID;

/**
 * An entity that names a library asset in one of its parts: just enough to tell a member which entity holds
 * the asset back.
 *
 * @param handle the entity's handle, unique among the live entities of its space
 */
public record AssetUser(UUID id, String handle, String name) {
}

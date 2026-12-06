package com.flowcortex.asset.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;

/**
 * Documents the write bodies for the published contract only; the routes read the raw JSON so that an absent
 * field (keep) differs from a wrong one (400 naming it).
 */
final class AssetBodies {

    private AssetBodies() {
    }

    /** Every field is optional; a field that is absent is left as it is. */
    @Schema(name = "AssetPatchBody")
    record AssetPatchBody(
            @Schema(description = "1-200 characters after trimming") String title,
            Boolean favorite,
            @Schema(description = "Replaces the tags: at most 20, each 1-40 characters, one per folded key")
            List<String> tags) {
    }

    @Schema(name = "AssetBulkBody")
    record AssetBulkBody(
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "1-200 asset ids; a repeated id counts once")
            List<UUID> ids,
            @Schema(requiredMode = RequiredMode.REQUIRED,
                    allowableValues = {"tag", "untag", "favorite", "unfavorite", "trash"}) String action,
            @Schema(description = "Required for tag and untag, 1-40 characters") String tag,
            @Schema(description = "With trash: also trash assets entities still use") Boolean force) {
    }
}

package com.flowcortex.workflow.api;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Reads the library images workflow owners use as covers. The asset module implements it. */
public interface CoverImages {

    /** An image of a workflow owner's library. */
    record Cover(UUID ownerId, UUID assetId) {
    }

    /**
     * An inline link for each cover that is a live image of that owner. One that is unknown, another owner's, not an
     * image, in the Trash or whose file is gone is absent. No covers gives an empty map.
     */
    Map<Cover, String> links(Collection<Cover> covers);
}

package com.flowcortex.entity.domain;

import com.flowcortex.entity.domain.BundleRules.RefusedKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The bundle part of an edit request after parsing. A {@code *Set} flag tells an absent key (keep) from a {@code null}
 * value (clear); {@code items} and {@code descriptor} are {@code null} when absent, and a {@code null} descriptor
 * leaves the stored one as it is.
 */
public record BundlePatchInput(Set<RefusedKey> refusedKeys, boolean sceneClassSet, String sceneClass,
        boolean isProductSet, Boolean isProduct, DescriptorInput descriptor, boolean coverItemSet, UUID coverItemId,
        List<ItemInput> items) {

    /**
     * A descriptor edit: {@code fields} replaces the stored fields and {@code sentence} the stored sentence when given.
     * {@code extraKeys} is true when the request object held any other key. Field values stay untyped so a non-text
     * value is refused here rather than at binding.
     */
    public record DescriptorInput(Map<String, Object> fields, String sentence, boolean extraKeys) {
    }
}

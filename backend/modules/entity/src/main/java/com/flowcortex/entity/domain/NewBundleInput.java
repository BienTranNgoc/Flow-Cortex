package com.flowcortex.entity.domain;

import com.flowcortex.entity.domain.BundleRules.RefusedKey;
import java.util.List;
import java.util.Set;

/**
 * The bundle part of a create request after parsing. {@code refusedKeys} names the kind-model keys the body carried;
 * {@code sceneClass} is the raw class text and {@code items} may be {@code null} for none.
 */
public record NewBundleInput(Set<RefusedKey> refusedKeys, String sceneClass, Boolean isProduct, List<ItemInput> items,
        Integer coverIndex) {
}

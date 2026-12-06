package com.flowcortex.entity.domain;

import java.util.UUID;

/**
 * An item entry as a request names it. With an {@code id} it keeps that stored item and may change only its label,
 * function and flags; without one it is a new item holding exactly one of {@code assetId} and {@code text}.
 * {@code labelSet} and {@code functionSet} tell an absent key (keep) from a {@code null} one (clear) on a kept item;
 * a {@code null} flag is absent. Machine values (source, confidence, caption) have no place here.
 */
public record ItemInput(UUID id, UUID assetId, String text, boolean labelSet, String label, boolean functionSet,
        String function, Boolean mention, Boolean isVoice) {
}

package com.flowcortex.entity.domain;

import java.util.UUID;

/**
 * An item of a bundle with every value stored for it. {@code id} is {@code null} for an item not stored yet.
 * Exactly one of {@code assetId} and {@code text} is set, by {@code valueType}; {@code mention} applies to text,
 * {@code isVoice} to audio. The machine values ({@code functionSource}, {@code functionConfidence},
 * {@code machineCaption}, {@code faceDetected}) are never written from a request.
 */
public record BundleItem(
        UUID id,
        ValueType valueType,
        int sort,
        String label,
        String function,
        MachineSource functionSource,
        Double functionConfidence,
        String machineCaption,
        UUID assetId,
        String text,
        Boolean mention,
        Boolean isVoice,
        Boolean faceDetected) {

    public BundleItem withSort(int newSort) {
        return new BundleItem(id, valueType, newSort, label, function, functionSource, functionConfidence, machineCaption,
                assetId, text, mention, isVoice, faceDetected);
    }

    public BundleItem withLabel(String newLabel) {
        return new BundleItem(id, valueType, sort, newLabel, function, functionSource, functionConfidence, machineCaption,
                assetId, text, mention, isVoice, faceDetected);
    }

    /** The function as a member states it: its source is {@code user_confirmed} and it has no confidence. */
    public BundleItem withMemberFunction(String newFunction) {
        MachineSource source = newFunction == null ? null : MachineSource.USER_CONFIRMED;
        return new BundleItem(id, valueType, sort, label, newFunction, source, null, machineCaption, assetId, text,
                mention, isVoice, faceDetected);
    }

    public BundleItem withMention(Boolean newMention) {
        return new BundleItem(id, valueType, sort, label, function, functionSource, functionConfidence, machineCaption,
                assetId, text, newMention, isVoice, faceDetected);
    }

    public BundleItem withIsVoice(Boolean newIsVoice) {
        return new BundleItem(id, valueType, sort, label, function, functionSource, functionConfidence, machineCaption,
                assetId, text, mention, newIsVoice, faceDetected);
    }
}

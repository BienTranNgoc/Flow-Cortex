package com.flowcortex.entity.domain;

/** Why one item of a bundle request was refused. The wire value is the {@code code} of an item error. */
public enum ItemErrorCode {
    VALUE_MISSING("valueMissing"),
    VALUE_AMBIGUOUS("valueAmbiguous"),
    ASSET_NOT_FOUND("assetNotFound"),
    TEXT_EMPTY("textEmpty"),
    TEXT_TOO_LONG("textTooLong"),
    TEXT_INVALID("textInvalid"),
    LABEL_INVALID("labelInvalid"),
    MENTION_NOT_APPLICABLE("mentionNotApplicable"),
    IS_VOICE_NOT_APPLICABLE("isVoiceNotApplicable"),
    ITEM_NOT_FOUND("itemNotFound"),
    DUPLICATE_ASSET("duplicateAsset"),
    FUNCTION_UNKNOWN("functionUnknown"),
    FUNCTION_CLASS_MISMATCH("functionClassMismatch");

    private final String wire;

    ItemErrorCode(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    /** The message key of the sentence that names this refusal. */
    public String messageKey() {
        return "entity.items." + wire;
    }
}

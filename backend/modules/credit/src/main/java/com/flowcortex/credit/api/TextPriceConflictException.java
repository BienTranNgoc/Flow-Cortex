package com.flowcortex.credit.api;

/** A price change that cannot be applied because the model's rows overlap in time or a concurrent change won. */
public class TextPriceConflictException extends RuntimeException {

    public TextPriceConflictException(String message) {
        super(message);
    }
}

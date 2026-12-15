package com.flowcortex.llm.ark;

/**
 * An Ark file could not be uploaded or never became usable; the attempt that needed it fails upstream. The
 * message names no file id.
 */
public final class ArkFileFailure extends RuntimeException {

    ArkFileFailure(String message) {
        super(message);
    }
}

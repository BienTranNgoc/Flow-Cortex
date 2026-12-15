package com.flowcortex.llm.ark;

/**
 * The call's time ran out before an Ark file was ready; the attempt that needed it ends with a timeout. A
 * file already uploaded has been recorded for the sweep.
 */
public final class ArkFileDeadline extends RuntimeException {

    ArkFileDeadline(String message) {
        super(message);
    }
}

package com.flowcortex.workflow.application;

/**
 * Whether a start that passes the clip guard takes a place of the daily allowance. A retry or a regenerate reuses a
 * run that already holds its place, so it is only checked. {@link RunStartGuards} sets the mode around the chain;
 * the default is {@link #CLAIM}.
 */
enum ClipClaimMode {
    CLAIM,
    CHECK_ONLY;

    private static final ThreadLocal<ClipClaimMode> CURRENT = new ThreadLocal<>();

    static ClipClaimMode current() {
        ClipClaimMode mode = CURRENT.get();
        return mode == null ? CLAIM : mode;
    }

    void around(Runnable chain) {
        ClipClaimMode before = CURRENT.get();
        CURRENT.set(this);
        try {
            chain.run();
        } finally {
            if (before == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(before);
            }
        }
    }
}

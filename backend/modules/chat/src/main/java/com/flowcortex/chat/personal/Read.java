package com.flowcortex.chat.personal;

/** The result of one read that may have failed: a value, or nothing when the read threw. */
record Read<T>(T value, boolean readable) {

    static <T> Read<T> of(T value) {
        return new Read<>(value, true);
    }

    static <T> Read<T> unreadable() {
        return new Read<>(null, false);
    }
}

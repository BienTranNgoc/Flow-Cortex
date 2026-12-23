package com.flowcortex.chat.memory;

/**
 * One fact operation the model asked for; label and value are null for a delete, {@code topic} is null when the
 * model named none that exists.
 */
record Verdict(Op op, String key, String label, String value, MemoryTopic topic) {

    enum Op { ADD, UPDATE, DELETE }

    Verdict(Op op, String key, String label, String value) {
        this(op, key, label, value, null);
    }
}

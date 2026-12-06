package com.flowcortex.chat.memory;

/** One fact operation the model asked for; label and value are null for a delete. */
record Verdict(Op op, String key, String label, String value) {

    enum Op { ADD, UPDATE, DELETE }
}

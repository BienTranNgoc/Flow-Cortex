package com.flowcortex.chat.memory;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** What a remembered fact is about; {@code OTHER} when nothing narrower fits or nobody said. */
public enum MemoryTopic {
    BRAND, AUDIENCE, STYLE, CONTENT, WORK, OTHER;

    /** The lower-case name stored with the fact, given to the model and sent to clients. */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<MemoryTopic> of(String wire) {
        return Arrays.stream(values()).filter(topic -> topic.wire().equals(wire)).findFirst();
    }
}

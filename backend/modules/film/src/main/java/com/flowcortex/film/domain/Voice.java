package com.flowcortex.film.domain;

import java.util.List;
import java.util.Set;

/**
 * One voice of the film's voice list: what the speech engine is asked for, what the writer is told about it, and its
 * gender, {@code female} or {@code male}, by which an engine that does not know the name chooses its own.
 */
public record Voice(String id, String description, String gender) {

    private static final Set<String> GENDERS = Set.of("female", "male");

    /** The voices that have an id, a description and a gender; the others are not offered. */
    public static List<Voice> usable(List<Voice> voices) {
        return voices.stream()
                .filter(voice -> voice.id() != null && !voice.id().isBlank() && voice.description() != null
                        && !voice.description().isBlank() && voice.gender() != null
                        && GENDERS.contains(voice.gender()))
                .toList();
    }
}

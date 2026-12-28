package com.flowcortex.entity.api;

import java.util.Optional;
import java.util.UUID;

/** Gives the characters a member saved to server modules that make a copy of them. */
public interface SavedCharacters {

    /**
     * A saved character with its first portrait. {@code description} is empty when the member wrote none. Bucket and
     * key say where the portrait lies, for a copy only, never for an answer to a member.
     */
    record SavedCharacter(String name, String description, String portraitBucket, String portraitKey) {

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "SavedCharacter[portraitKey=" + portraitKey + "]";
        }
    }

    /**
     * The live character {@code id} of the owner's personal space. Empty for one that does not exist, has no portrait,
     * is another kind of entity or belongs to any other space, without telling which.
     */
    Optional<SavedCharacter> find(UUID ownerId, UUID id);
}

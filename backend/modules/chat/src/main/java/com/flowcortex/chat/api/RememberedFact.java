package com.flowcortex.chat.api;

import java.time.Instant;
import java.util.UUID;

/**
 * A remembered member fact from chat memory, keyed uniquely per owner.
 */
public record RememberedFact(UUID id, String key, String label, String value, Instant updatedAt) {
}

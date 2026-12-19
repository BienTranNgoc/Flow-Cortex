package com.flowcortex.media.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * The {@code vendorWait} block of a {@code heartbeat} progress message, shape of
 * {@code contracts/media-progress.schema.json}: where the vendor job stands while the worker waits for it.
 * The eta is a range in seconds until done.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record VendorWait(
        @NotNull Phase phase,
        @Min(0) Integer queuePosition,
        @Min(0) Integer etaMinSeconds,
        @Min(0) Integer etaMaxSeconds) {

    /** The closed {@code vendorWait.phase} enum of the progress schema. */
    public enum Phase {
        IN_QUEUE("in_queue"),
        STARTING_MACHINE("starting_machine"),
        NO_CAPACITY("no_capacity"),
        RENDERING("rendering");

        private final String value;

        Phase(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }
    }
}

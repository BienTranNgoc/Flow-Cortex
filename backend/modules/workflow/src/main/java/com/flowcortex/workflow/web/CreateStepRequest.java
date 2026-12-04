package com.flowcortex.workflow.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * A step to add; {@code config}, when set, must be a JSON object. {@code position}, when set, is the order the step
 * takes, from 1 to the step count plus one; absent appends.
 */
record CreateStepRequest(
        @NotBlank String type, @Size(max = 255) String name, @Size(max = 255) String inputRef,
        @Schema(type = "object") JsonNode config, Integer position) {
}

package com.flowcortex.workflow.web.advideo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request body to clone a finished Ad Video run and redo only selected clip or lip-sync steps. */
public record RedoAdVideoRequest(
        @NotEmpty @Size(max = 3) List<@NotNull @Positive Integer> redoSteps,
        @Size(max = 500) String sceneNote,
        Boolean acknowledgeCost) {
}

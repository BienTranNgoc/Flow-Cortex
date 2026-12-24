package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSuggestionState;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the CV document endpoints answer. */
public final class CvDocumentViews {

    private CvDocumentViews() {
    }

    public record CvDocumentView(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID runId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = RequiredMode.REQUIRED) int revision,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant updatedAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSection> sections,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSuggestionState> states,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSuggestion> suggestions) {
    }

    /**
     * A suggestion with the places of its original in the current texts; {@code openedItemId} is the item where it
     * was found once at opening.
     */
    public record CvSuggestion(
            @Schema(requiredMode = RequiredMode.REQUIRED) String id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String section,
            @Schema(requiredMode = RequiredMode.REQUIRED) String original,
            @Schema(requiredMode = RequiredMode.REQUIRED) String improved,
            @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSuggestionPlace> places,
            @Schema(types = {"string", "null"}) String openedItemId,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean hasBlank,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> unsupportedNumbers) {
    }

    /** A place in the current item texts, in UTF-16 units. */
    public record CvSuggestionPlace(
            @Schema(requiredMode = RequiredMode.REQUIRED) String itemId,
            @Schema(requiredMode = RequiredMode.REQUIRED) int start,
            @Schema(requiredMode = RequiredMode.REQUIRED) int length) {
    }

    public record CvDocumentSummary(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID runId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = RequiredMode.REQUIRED) int revision,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant updatedAt) {
    }

    public record CvVersionSummary(
            @Schema(requiredMode = RequiredMode.REQUIRED) long id,
            @Schema(requiredMode = RequiredMode.REQUIRED) int revision,
            @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {
    }

    public record CvVersionView(
            @Schema(requiredMode = RequiredMode.REQUIRED) long id,
            @Schema(requiredMode = RequiredMode.REQUIRED) int revision,
            @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSection> sections,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSuggestionState> states) {
    }
}

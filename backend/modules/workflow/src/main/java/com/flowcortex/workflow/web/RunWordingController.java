package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.WordingSuggestions;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The wording suggested from the caller's own run; an unknown or foreign run is a 404. */
@RestController
@RequestMapping("/api/v1/runs/{id}/wording-suggestions")
class RunWordingController {

    private final WordingSuggestions suggestions;
    private final CurrentUserResolver currentUserResolver;

    RunWordingController(WordingSuggestions suggestions, CurrentUserResolver currentUserResolver) {
        this.suggestions = suggestions;
        this.currentUserResolver = currentUserResolver;
    }

    record WordingPairResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String zh,
            @Schema(requiredMode = RequiredMode.REQUIRED) String vi,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String current,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean declined) {
    }

    record WordingSuggestionsResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) WordingSuggestions.Status status,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<WordingPairResponse> pairs) {

        private static WordingSuggestionsResponse from(WordingSuggestions.Suggestions found) {
            return new WordingSuggestionsResponse(found.status(), found.pairs().stream()
                    .map(pair -> new WordingPairResponse(pair.zh(), pair.vi(), pair.current(), pair.declined()))
                    .toList());
        }
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<WordingSuggestionsResponse> getWordingSuggestions(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id) {
        return ResponseEntity.ok(WordingSuggestionsResponse.from(
                suggestions.get(currentUserResolver.require(jwt), id)));
    }
}

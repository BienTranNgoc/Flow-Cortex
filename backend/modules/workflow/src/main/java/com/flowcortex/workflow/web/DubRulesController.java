package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.DubRules;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The caller's own wording memory; an unknown or foreign entry is a 404. */
@RestController
@RequestMapping("/api/v1/dub-rules")
class DubRulesController {

    private final DubRules rules;
    private final CurrentUserResolver currentUserResolver;

    DubRulesController(DubRules rules, CurrentUserResolver currentUserResolver) {
        this.rules = rules;
        this.currentUserResolver = currentUserResolver;
    }

    /** An omitted switch is off: the pair is remembered, and never in place of another wording. */
    record SaveDubRuleRequest(@NotBlank String zh, @NotBlank String vi, Boolean declined, Boolean replace) {
    }

    record DubRuleResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String zh,
            @Schema(requiredMode = RequiredMode.REQUIRED) String vi,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean declined,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {

        private static DubRuleResponse from(DubRules.Rule rule) {
            return new DubRuleResponse(rule.id(), rule.zh(), rule.vi(), rule.declined(), rule.createdAt());
        }
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<List<DubRuleResponse>> listDubRules(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(rules.list(currentUserResolver.require(jwt)).stream()
                .map(DubRuleResponse::from).toList());
    }

    @ResponseStatus(HttpStatus.OK)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DubRuleResponse> saveDubRule(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody SaveDubRuleRequest request) {
        return ResponseEntity.ok(DubRuleResponse.from(rules.save(currentUserResolver.require(jwt), request.zh(),
                request.vi(), Boolean.TRUE.equals(request.declined()), Boolean.TRUE.equals(request.replace()))));
    }

    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{id}")
    ResponseEntity<Void> deleteDubRule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        rules.delete(currentUserResolver.require(jwt), id);
        return ResponseEntity.noContent().build();
    }
}

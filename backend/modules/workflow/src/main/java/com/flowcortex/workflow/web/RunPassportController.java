package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.VideoPassports;
import com.flowcortex.workflow.application.VideoPassports.OwnerPassport;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The passport of the caller's own run; an unknown or foreign run is a 404. */
@RestController
@RequestMapping("/api/v1/runs/{id}/passport")
class RunPassportController {

    private final VideoPassports passports;
    private final CurrentUserResolver currentUserResolver;

    RunPassportController(VideoPassports passports, CurrentUserResolver currentUserResolver) {
        this.passports = passports;
        this.currentUserResolver = currentUserResolver;
    }

    /** An omitted {@code showLines} keeps the lines hidden; it is ignored when the run already has a passport. */
    record CreatePassportRequest(Boolean showLines) {
    }

    /** An omitted setting stays as it is. */
    record UpdatePassportRequest(Boolean showLines, Boolean enabled) {
    }

    /** {@code url} and {@code qr} are {@code null} while no public address is configured. */
    record OwnerPassportResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String code,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String url,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String qr,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean enabled,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean showLines,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {

        static OwnerPassportResponse from(OwnerPassport passport) {
            return new OwnerPassportResponse(passport.code(), passport.url(), passport.qr(), passport.enabled(),
                    passport.showLines(), passport.createdAt());
        }
    }

    @ResponseStatus(HttpStatus.OK)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OwnerPassportResponse> createRunPassport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody CreatePassportRequest request) {
        return ResponseEntity.ok(OwnerPassportResponse.from(passports.create(currentUserResolver.require(jwt), id,
                Boolean.TRUE.equals(request.showLines()))));
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OwnerPassportResponse> getRunPassport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.ok(OwnerPassportResponse.from(passports.get(currentUserResolver.require(jwt), id)));
    }

    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OwnerPassportResponse> updateRunPassport(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody UpdatePassportRequest request) {
        return ResponseEntity.ok(OwnerPassportResponse.from(passports.change(currentUserResolver.require(jwt), id,
                request.showLines(), request.enabled())));
    }
}

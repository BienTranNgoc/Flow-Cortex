package com.flowcortex.settings.web;

import com.flowcortex.settings.application.AuthLookService;
import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The look the public sign-in pages wear now. Anonymous, so it says nothing else about the schedule. */
@RestController
@RequestMapping("/api/v1/auth-look")
class AuthLookController {

    private static final String DEFAULT_LOOK = "default";

    private final AuthLookService looks;

    AuthLookController(AuthLookService looks) {
        this.looks = looks;
    }

    @Schema(name = "AuthLook")
    record AuthLookResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"default", "christmas", "tet"})
            String look,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}, format = "date-time")
            Instant endsAt) {
    }

    @Operation(operationId = "getAuthLook")
    @SecurityRequirements
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AuthLookResponse> get() {
        AuthLookResponse body = looks.live()
                .map(AuthLookController::of)
                .orElseGet(() -> new AuthLookResponse(DEFAULT_LOOK, null));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static AuthLookResponse of(Period period) {
        return new AuthLookResponse(period.look(), period.endsAt());
    }
}

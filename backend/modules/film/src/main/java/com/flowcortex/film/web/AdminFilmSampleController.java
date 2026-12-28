package com.flowcortex.film.web;

import com.flowcortex.film.application.FilmSamples;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.audit.AdminAudit;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Marks a finished film as a sample and takes the mark away; both need their own permission and are audited. */
@RestController
@RequestMapping("/api/v1/admin/films/{id}/sample")
class AdminFilmSampleController {

    private final FilmSamples samples;

    AdminFilmSampleController(FilmSamples samples) {
        this.samples = samples;
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "markFilmSample")
    @RequirePermission(Permission.CONTENT_FILM_SAMPLE_MANAGE)
    @AdminAudit("film_sample.mark")
    void mark(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        samples.mark(UUID.fromString(jwt.getSubject()), id);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "unmarkFilmSample")
    @RequirePermission(Permission.CONTENT_FILM_SAMPLE_MANAGE)
    @AdminAudit("film_sample.unmark")
    void unmark(@PathVariable UUID id) {
        samples.unmark(id);
    }
}

package com.flowcortex.film.web;

import com.flowcortex.film.application.FilmService;
import com.flowcortex.film.infrastructure.FilmStore.Confirmed;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.audit.AdminAudit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reads what the owner of a film confirmed about pictures of real people, also after the film is deleted for good. */
@RestController
@RequestMapping("/api/v1/admin/films/{id}/people-confirmation")
class AdminFilmConfirmationController {

    /** {@code text} is what the member read and confirmed, in {@code language}. */
    record FilmPeopleConfirmation(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID filmId,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID ownerId,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant confirmedAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) String language,
            @Schema(requiredMode = RequiredMode.REQUIRED) String text,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<UUID> pictureIds) {
    }

    private final FilmService films;

    AdminFilmConfirmationController(FilmService films) {
        this.films = films;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getFilmPeopleConfirmation")
    @RequirePermission(Permission.CONTENT_FILM_CONFIRMATION_VIEW)
    @AdminAudit("film_confirmation.view")
    ResponseEntity<FilmPeopleConfirmation> read(@PathVariable UUID id) {
        Confirmed stored = films.confirmation(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new FilmPeopleConfirmation(
                stored.filmId(), stored.ownerId(), stored.confirmedAt(), stored.confirmation().language(),
                stored.confirmation().text(), stored.confirmation().pictureIds()));
    }
}

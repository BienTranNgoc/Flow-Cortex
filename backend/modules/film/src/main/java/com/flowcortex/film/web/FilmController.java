package com.flowcortex.film.web;

import com.flowcortex.film.application.FilmActions;
import com.flowcortex.film.application.FilmAssistant;
import com.flowcortex.film.application.FilmLibrary;
import com.flowcortex.film.application.FilmPrices;
import com.flowcortex.film.application.FilmService;
import com.flowcortex.film.application.FilmStart;
import com.flowcortex.film.application.FilmView;
import com.flowcortex.film.application.FilmViews;
import com.flowcortex.film.application.SceneChecks;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A member's films. Every route refuses while film studio is off; a film of somebody else is not found. */
@RestController
@RequestMapping(path = "/api/v1/films", produces = MediaType.APPLICATION_JSON_VALUE)
class FilmController {

    /** The price the member saw on the button pressed. */
    record FilmAgreement(@Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    /** The price of the rebuild and the {@code after} the page shows with it. */
    record FilmRebuildPress(@Schema(requiredMode = RequiredMode.REQUIRED) Integer after,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    /** The scenes to shoot again and the price of their clips together. */
    record FilmReshoot(@Schema(requiredMode = RequiredMode.REQUIRED) List<FilmActions.Retake> scenes,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    /** A change to try on the picture of a shot scene; {@code after} is the number of tries the page shows for it. */
    record FilmSceneChange(@Schema(requiredMode = RequiredMode.REQUIRED) String change,
            @Schema(requiredMode = RequiredMode.REQUIRED) Integer after,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "FilmSceneChange[after=" + after + ", credits=" + credits + "]";
        }
    }

    /** The made clip of the scene to put in use. */
    record FilmTakeChoice(@Schema(requiredMode = RequiredMode.REQUIRED) UUID takeId) {
    }

    record FilmCardWords(@Schema(requiredMode = RequiredMode.REQUIRED) String text) {

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "FilmCardWords[]";
        }
    }

    /**
     * Change how the character or place {@code subjectId} looks, {@code after} being the tries the page shows for it,
     * or with no subject give one change to all scenes.
     */
    record FilmLook(UUID subjectId, @Schema(requiredMode = RequiredMode.REQUIRED) String change, Integer after,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    /** Make one sheet, place, picture or line again; {@code after} is the number of tries the page shows for it. */
    record FilmRedo(@Schema(requiredMode = RequiredMode.REQUIRED) FilmActions.Redone kind, String note,
            @Schema(requiredMode = RequiredMode.REQUIRED) Integer after,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    record FilmWords(@Schema(requiredMode = RequiredMode.REQUIRED) String words,
            @Schema(requiredMode = RequiredMode.REQUIRED) Integer after,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    record FilmVoiceChange(@Schema(requiredMode = RequiredMode.REQUIRED) String voice,
            @Schema(requiredMode = RequiredMode.REQUIRED) Long credits) {
    }

    record FilmCreated(@Schema(requiredMode = RequiredMode.REQUIRED) UUID id) {
    }

    record FilmList(@Schema(requiredMode = RequiredMode.REQUIRED) List<FilmLibrary.Card> films) {
    }

    record FilmRename(@Schema(requiredMode = RequiredMode.REQUIRED) String title) {
    }

    private static final int MOST_LISTED = 24;

    private final FilmService films;
    private final FilmActions actions;
    private final FilmViews views;
    private final FilmLibrary library;
    private final SceneChecks checks;
    private final FilmAssistant assistant;

    FilmController(FilmService films, FilmActions actions, FilmViews views, FilmLibrary library,
            SceneChecks checks, FilmAssistant assistant) {
        this.films = films;
        this.actions = actions;
        this.checks = checks;
        this.assistant = assistant;
        this.views = views;
        this.library = library;
    }

    @GetMapping
    @Operation(operationId = "listFilms")
    FilmList list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "12") int limit) {
        return new FilmList(library.newest(owner(jwt), Math.clamp(limit, 1, MOST_LISTED)));
    }

    @PatchMapping("/{id}")
    @Operation(operationId = "renameFilm")
    FilmView rename(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FilmRename rename) {
        library.rename(owner(jwt), id, rename.title());
        return view(owner(jwt), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteFilm")
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        library.delete(owner(jwt), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createFilm")
    FilmCreated create(@AuthenticationPrincipal Jwt jwt, @RequestBody FilmStart start) {
        return new FilmCreated(films.start(owner(jwt), start).filmId());
    }

    @GetMapping("/estimate")
    @Operation(operationId = "getFilmEstimate")
    FilmPrices.Estimate estimate(@AuthenticationPrincipal Jwt jwt) {
        return films.estimate(owner(jwt));
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getFilm")
    FilmView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/storyboard")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "startFilmStoryboard")
    FilmView storyboard(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody FilmAgreement agreement) {
        actions.storyboard(owner(jwt), id, agreement.credits());
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/shoot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "shootFilm")
    FilmView shoot(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FilmAgreement agreement) {
        actions.shoot(owner(jwt), id, agreement.credits());
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/resume")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "resumeFilm")
    FilmView resume(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FilmAgreement agreement) {
        actions.resume(owner(jwt), id, agreement.credits());
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/rebuild")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "rebuildFilm")
    FilmView rebuild(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FilmRebuildPress press) {
        actions.rebuild(owner(jwt), id, press.after(), press.credits());
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/scenes/reshoot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "reshootFilmScenes")
    FilmView reshoot(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FilmReshoot reshoot) {
        actions.reshoot(owner(jwt), id, reshoot.scenes(), reshoot.credits());
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/scenes/{sceneId}/change")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "previewFilmChange")
    FilmView preview(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID sceneId,
            @RequestBody FilmSceneChange change) {
        actions.preview(owner(jwt), id, sceneId, change.change(), change.after(), change.credits());
        return view(owner(jwt), id);
    }

    @PutMapping("/{id}/scenes/{sceneId}/take")
    @Operation(operationId = "chooseFilmTake")
    FilmView choose(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID sceneId,
            @RequestBody FilmTakeChoice choice) {
        actions.choose(owner(jwt), id, sceneId, choice.takeId());
        return view(owner(jwt), id);
    }

    @PutMapping("/{id}/scenes/{sceneId}/card")
    @Operation(operationId = "rewriteFilmCard")
    FilmView rewriteCard(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID sceneId,
            @RequestBody FilmCardWords words) {
        actions.rewriteCard(owner(jwt), id, sceneId, words.text());
        return view(owner(jwt), id);
    }

    @PostMapping("/{id}/items/{itemId}/redo")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "redoFilmItem")
    FilmView redo(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID itemId,
            @RequestBody FilmRedo redo) {
        actions.redo(owner(jwt), id, itemId, redo.kind(), redo.note(), redo.after(), redo.credits());
        return view(owner(jwt), id);
    }

    /** Has every clip in use without a result looked at, for nothing. */
    @PostMapping("/{id}/checks")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "checkFilmScenes")
    FilmView check(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        checks.press(owner(jwt), id);
        return view(owner(jwt), id);
    }

    /** Answers a question about the film, for nothing. It changes nothing: what it proposes the member presses. */
    @PostMapping("/{id}/assistant")
    @Operation(operationId = "askFilmAssistant")
    FilmAssistant.Answer ask(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody FilmAssistant.Question question) {
        return assistant.ask(owner(jwt), id, question);
    }

    @PostMapping("/{id}/looks")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "changeFilmLook")
    FilmView look(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FilmLook look) {
        actions.look(owner(jwt), id, look.subjectId(), look.change(), look.after(), look.credits());
        return view(owner(jwt), id);
    }

    @PutMapping("/{id}/lines/{lineId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "rewriteFilmLine")
    FilmView rewrite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID lineId,
            @RequestBody FilmWords words) {
        actions.rewrite(owner(jwt), id, lineId, words.words(), words.after(), words.credits());
        return view(owner(jwt), id);
    }

    @PutMapping("/{id}/speakers/{who}/voice")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "changeFilmVoice")
    FilmView voice(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable String who,
            @RequestBody FilmVoiceChange change) {
        actions.voice(owner(jwt), id, who, change.voice(), change.credits());
        return view(owner(jwt), id);
    }

    private FilmView view(UUID ownerId, UUID filmId) {
        return views.of(films.get(ownerId, filmId));
    }

    private static UUID owner(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}

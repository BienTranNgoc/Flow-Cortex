package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmNames;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.trash.api.TrashBin;
import com.flowcortex.trash.api.TrashRecord;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A member's own films: their list, their names and the way to the Trash. */
@Service
public class FilmLibrary {

    private static final String LOCATION_CODE = "trash.location.films";

    /** One film in the list; {@code pictureUrl} is the first scene picture there is. */
    @Schema(name = "FilmCard")
    public record Card(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            String title,
            @Schema(requiredMode = RequiredMode.REQUIRED) FilmSituation.Status status,
            String pictureUrl,
            @Schema(requiredMode = RequiredMode.REQUIRED) int clipsDone,
            @Schema(requiredMode = RequiredMode.REQUIRED) int clipsTotal) {
    }

    private final FilmService films;
    private final FilmStore store;
    private final FilmViews views;
    private final FilmPrices prices;
    private final TrashBin trash;
    private final Clock clock;

    FilmLibrary(FilmService films, FilmStore store, FilmViews views, FilmPrices prices, TrashBin trash, Clock clock) {
        this.films = films;
        this.store = store;
        this.views = views;
        this.prices = prices;
        this.trash = trash;
        this.clock = clock;
    }

    /** The newest films first. Prices come from those kept for a minute, never read again for the list. */
    public List<Card> newest(UUID ownerId, int limit) {
        films.requireEnabled();
        return store.readNewest(ownerId, limit).stream().map(this::card).toList();
    }

    private Card card(Film.Content content) {
        Film film = content.film();
        boolean written = film.scriptState() == Film.ScriptState.WRITTEN;
        FilmSituation now = FilmSituation.of(content, written ? prices.remaining(content, false, false) : null,
                written ? prices.remaining(content, true, false) : null);
        String picture = content.scenes().stream()
                .map(scene -> views.shown(content, new Item(FilmTake.Kind.PICTURE, scene.id()),
                        "scene-" + scene.position()))
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
        int clipsDone = (int) content.scenes().stream()
                .filter(scene -> FilmSituation.state(content, new Item(FilmTake.Kind.CLIP, scene.id()))
                        == FilmSituation.ItemState.DONE)
                .count();
        return new Card(film.id(), film.title(), now.status(), picture, clipsDone, content.scenes().size());
    }

    /**
     * Names the owner's film; a later script or redo keeps the name.
     *
     * @throws UnprocessableEntityException for a name that is empty, above 120 characters or more than one line
     */
    public void rename(UUID ownerId, UUID filmId, String title) {
        films.requireEnabled();
        String name = Objects.requireNonNullElse(title, "").strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > FilmNames.MAX
                || name.codePoints().anyMatch(FilmLibrary::breaksTheLine)) {
            throw new UnprocessableEntityException(new LocalizedMessage("film.title.invalid"), "FILM_TITLE");
        }
        if (!store.rename(ownerId, filmId, name)) {
            throw FilmService.notFound();
        }
    }

    private static boolean breaksTheLine(int code) {
        int type = Character.getType(code);
        return Character.isISOControl(code) || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR;
    }

    /** Moves the owner's film to the Trash, in one transaction with the Trash's entry. */
    @Transactional
    public void delete(UUID ownerId, UUID filmId) {
        films.requireEnabled();
        String title = store.trash(ownerId, filmId, clock.instant()).orElseThrow(FilmService::notFound);
        trash.record(new TrashRecord(FilmTrashProvider.TYPE, filmId.toString(), ownerId, ownerId,
                title.isBlank() ? null : title, LOCATION_CODE));
    }
}

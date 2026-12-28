package com.flowcortex.film.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmFrame;
import com.flowcortex.film.domain.FilmStyle;
import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Starts a film and reads one for its owner. Both are refused while film studio is switched off. */
@Service
public class FilmService {

    static final int MAX_INPUT = 50_000;
    static final int MAX_REQUEST_KEY = 100;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** {@code created} is false when the key had already made this film. */
    public record Started(UUID filmId, boolean created) {
    }

    private final FilmStore store;
    private final ScriptWriter writer;
    private final FilmProperties properties;
    private final FilmPrices prices;
    private final CreditAccounts credits;
    private final FilmRunner runner;
    private final FilmScripts scripts;
    private final FilmReferences references;
    private final Clock clock;

    FilmService(FilmStore store, ScriptWriter writer, FilmProperties properties, FilmPrices prices,
            CreditAccounts credits, FilmRunner runner, FilmScripts scripts, FilmReferences references, Clock clock) {
        this.store = store;
        this.writer = writer;
        this.properties = properties;
        this.prices = prices;
        this.credits = credits;
        this.runner = runner;
        this.scripts = scripts;
        this.references = references;
        this.clock = clock;
    }

    /** The prices shown before a film is started. */
    public FilmPrices.Estimate estimate(UUID ownerId) {
        requireEnabled();
        return prices.estimate(ownerId, models());
    }

    /** @throws LocalizedStatusException 503 while film studio is switched off */
    public void requireEnabled() {
        if (!properties.enabled()) {
            throw unavailable(new LocalizedMessage("film.disabled"));
        }
    }

    /**
     * Stores one film per owner and request key and has its script written behind the answer. Charges nothing.
     *
     * @throws LocalizedStatusException     503 while switched off or while the script writer cannot be used
     * @throws UnprocessableEntityException for input outside the limits, a picture, saved character or music file that
     *                                      cannot be used, and a picture or character without the answer or
     *                                      confirmation about real people; no film is made
     * @throws InsufficientCreditsException when the balance is below the expected storyboard price; no film is made
     * @throws FilmScriptLimitException     above the member's limits on scripts; no film is made
     */
    public Started start(UUID ownerId, FilmStart start) {
        requireEnabled();
        if (blank(start.requestKey()) || start.requestKey().length() > MAX_REQUEST_KEY) {
            throw refused(new LocalizedMessage("film.input.requestKey"), "FILM_REQUEST_KEY");
        }
        Optional<UUID> first = store.findIdByRequestKey(ownerId, start.requestKey());
        if (first.isPresent()) {
            return new Started(first.get(), false);
        }
        FilmStyle style = validate(start, JSON.writeValueAsString(start));
        FilmReferences.check(start);
        if (!writer.available()) {
            throw unavailable(new LocalizedMessage("film.writer.unavailable"));
        }
        requireBalance(ownerId);
        String frame = Objects.requireNonNullElse(start.frame(), FilmFrame.LANDSCAPE.key());
        if (start.bringsFiles()) {
            // Else every press above the limits would write copies.
            scripts.requireRoom(ownerId);
        }
        // Last before the film is stored, and outside its transaction. The copies expire until the film keeps them.
        FilmReferences.Copies copies = references.copy(ownerId, start);
        Film.New film = new Film.New(UUID.randomUUID(), ownerId, start.requestKey(),
                JSON.writeValueAsString(start.words()),
                new Film.Input(start.story().strip(), Objects.requireNonNullElse(start.note(), "").strip(),
                        start.wishedSecondsMin(), start.wishedSecondsMax()),
                style.key(), frame, models(), ScriptRules.RECIPE_VERSION, start.ceilingCredits(), clock.instant(),
                copies.references(), copies.confirmation(), copies.music());
        if (scripts.start(film)) {
            runner.write(film.id());
            return new Started(film.id(), true);
        }
        return new Started(store.findIdByRequestKey(ownerId, start.requestKey()).orElseThrow(), false);
    }

    private Film.Models models() {
        return new Film.Models(properties.imageModel(), properties.videoProfile(), properties.videoResolution(),
                properties.speechProfile());
    }

    private void requireBalance(UUID ownerId) {
        if (!credits.enabled()) {
            return;
        }
        Long expected = prices.estimate(ownerId, models()).expectedCredits();
        if (expected != null && credits.balance(ownerId) < expected) {
            throw new InsufficientCreditsException(credits.balance(ownerId), expected);
        }
    }

    /**
     * The owner's film with all it holds.
     *
     * @throws NotFoundException for a film that does not exist, is in the Trash or is somebody else's, without
     *                           telling which
     */
    public Film.Content get(UUID ownerId, UUID filmId) {
        requireEnabled();
        return store.read(filmId)
                .filter(found -> found.film().ownerId().equals(ownerId) && found.film().deletedAt() == null)
                .orElseThrow(FilmService::notFound);
    }

    static NotFoundException notFound() {
        return new NotFoundException(new LocalizedMessage("film.notFound"), "FILM_NOT_FOUND");
    }

    /**
     * What a film's owner confirmed about pictures of real people, for administrators; also of a deleted film and
     * while film studio is switched off.
     *
     * @throws NotFoundException when nothing was confirmed for {@code filmId}
     */
    public FilmStore.Confirmed confirmation(UUID filmId) {
        return store.confirmation(filmId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("film.notFound"), "FILM_NOT_FOUND"));
    }

    private static FilmStyle validate(FilmStart start, String given) {
        if (blank(start.story())) {
            throw refused(new LocalizedMessage("film.input.story"), "FILM_STORY_REQUIRED");
        }
        if (given.length() > MAX_INPUT) {
            throw refused(new LocalizedMessage("film.input.tooLong"), "FILM_INPUT_TOO_LONG");
        }
        if (start.story().indexOf('\0') >= 0 || start.note() != null && start.note().indexOf('\0') >= 0) {
            throw refused(new LocalizedMessage("film.input.characters"), "FILM_INPUT_CHARACTERS");
        }
        if (start.frame() != null && FilmFrame.of(start.frame()).isEmpty()) {
            throw refused(new LocalizedMessage("film.input.frame"), "FILM_FRAME");
        }
        if (start.ceilingCredits() != null && start.ceilingCredits() < 0) {
            throw refused(new LocalizedMessage("film.input.ceiling"), "FILM_CEILING");
        }
        return FilmStyle.of(Objects.requireNonNullElse(start.style(), FilmStyle.THREE_D.key()))
                .orElseThrow(() -> refused(new LocalizedMessage("film.input.style"), "FILM_STYLE"));
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    private static LocalizedStatusException unavailable(LocalizedMessage message) {
        return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }

    private static UnprocessableEntityException refused(LocalizedMessage message, String code) {
        return new UnprocessableEntityException(message, code);
    }
}

package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Prices a film's work by asking the engine what each of its runs costs. A price is {@code null} when a part of it
 * has none, or while the engine is switched off.
 */
@Component
public class FilmPrices {

    private static final Logger LOG = LoggerFactory.getLogger(FilmPrices.class);
    private static final Duration KEPT = Duration.ofSeconds(60);
    private static final int KEPT_ENTRIES = 500;
    /** The script a film is expected to have, for the price shown before there is one. */
    static final int USUAL_CHARACTERS = 3;
    static final int USUAL_PLACES = 3;
    static final int USUAL_SCENES = 12;
    static final int USUAL_LINES = 14;
    static final int USUAL_CAST = 2;
    /** A clip has one price whatever its length, so a second is priced as this share of it. */
    static final int USUAL_SCENE_SECONDS = 6;

    /** Before a film exists: what its storyboard is expected to cost and can at most cost, and a second of shooting. */
    @Schema(name = "FilmEstimate")
    public record Estimate(Long expectedCredits, Long highestCredits, Long shootSecondCredits) {
    }

    private record Priced(long credits, Instant at) {
    }

    private record Key(FilmTake.Kind kind, Film.Models models, int references, int recipeVersion) {
    }

    private final SystemRuns runs;
    private final Clock clock;
    private final Map<Key, Priced> kept = new ConcurrentHashMap<>();

    FilmPrices(SystemRuns runs, Clock clock) {
        this.runs = runs;
        this.clock = clock;
    }

    /**
     * The price of the storyboard items not made yet, or of the clips and finishing runs not made yet. Each distinct
     * run is asked for once, also for a {@code fresh} price.
     */
    Long remaining(Film.Content content, boolean shoot, boolean fresh) {
        return shoot ? shoot(content, fresh).total()
                : sum(content, FilmSituation.storyboardItems(content), new HashMap<>(), fresh);
    }

    /** What the shoot still costs: the clips, and the steps of the finishing. Both {@code null} or neither. */
    record ShootPrice(Long clips, Long finish) {

        Long total() {
            return add(clips, finish, 1);
        }
    }

    ShootPrice shoot(Film.Content content, boolean fresh) {
        Map<Boolean, List<Item>> parts = FilmSituation.shootItems(content).stream()
                .collect(Collectors.partitioningBy(item -> item.kind() == FilmTake.Kind.CLIP));
        Map<Key, Long> asked = new HashMap<>();
        Long clips = sum(content, parts.get(true), asked, fresh);
        Long finish = clips == null ? null : sum(content, parts.get(false), asked, fresh);
        return finish == null ? new ShootPrice(null, null) : new ShootPrice(clips, finish);
    }

    /** What putting the film together again costs now, also while that is not offered. */
    Long rebuild(Film.Content content, boolean fresh) {
        return total(content, FilmSituation.toBuild(content), new HashMap<>(), fresh);
    }

    private Long sum(Film.Content content, List<Item> items, Map<Key, Long> asked, boolean fresh) {
        return total(content, items.stream().filter(item -> FilmSituation.left(content, item)).toList(), asked, fresh);
    }

    private Long total(Film.Content content, List<Item> items, Map<Key, Long> asked, boolean fresh) {
        Long total = 0L;
        for (Item item : items) {
            if (total != null) {
                Key key = key(content.film(), item.kind(), references(content, item));
                if (!asked.containsKey(key)) {
                    asked.put(key, price(content.film(), key, fresh));
                }
                total = add(total, asked.get(key), 1);
            }
        }
        return total;
    }

    /** What the one run of this item costs. */
    Long one(Film.Content content, Item item, boolean fresh) {
        return price(content.film(), item.kind(), references(content, item), fresh);
    }

    /** What one clip of the film costs. */
    Long clip(Film film, boolean fresh) {
        return price(film, FilmTake.Kind.CLIP, 0, fresh);
    }

    Estimate estimate(UUID ownerId, Film.Models models) {
        Film film = standIn(ownerId, models);
        Long clip = price(film, FilmTake.Kind.CLIP, 0, false);
        Long expected = storyboard(film, USUAL_CHARACTERS, USUAL_PLACES, USUAL_SCENES, USUAL_LINES, USUAL_CAST + 1);
        Long highest = storyboard(film, ScriptRules.MAX_CHARACTERS, ScriptRules.MAX_PLACES, ScriptRules.MAX_SCENES,
                ScriptRules.MAX_LINES, ScriptRules.MAX_CHARACTERS + 1);
        return new Estimate(expected, highest, clip == null ? null : Math.ceilDiv(clip, USUAL_SCENE_SECONDS));
    }

    private Long storyboard(Film film, int characters, int places, int scenes, int lines, int references) {
        Long total = add(0L, price(film, FilmTake.Kind.CHARACTER, 0, false), characters + places);
        total = add(total, price(film, FilmTake.Kind.PICTURE, references, false), scenes);
        return add(total, price(film, FilmTake.Kind.LINE, 0, false), lines);
    }

    private static Long add(Long total, Long price, int times) {
        return total == null || price == null ? null : total + price * times;
    }

    private static int references(Film.Content content, Item item) {
        if (item.kind() != FilmTake.Kind.PICTURE) {
            return 0;
        }
        return content.scenes().stream().filter(scene -> scene.id().equals(item.id()))
                .mapToInt(scene -> (int) scene.characterIds().stream().distinct().count() + 1)
                .findFirst().orElse(0);
    }

    private Long price(Film film, FilmTake.Kind kind, int references, boolean fresh) {
        return price(film, key(film, kind, references), fresh);
    }

    /** A sheet and a place are the same run to price. */
    private static Key key(Film film, FilmTake.Kind kind, int references) {
        return new Key(kind == FilmTake.Kind.PLACE ? FilmTake.Kind.CHARACTER : kind, film.models(), references,
                film.recipeVersion());
    }

    /** One run's price; a {@code fresh} one is read from the rates again, as the start will. */
    private Long price(Film film, Key key, boolean fresh) {
        Instant now = clock.instant();
        Priced known = kept.get(key);
        if (!fresh && known != null && known.at().plus(KEPT).isAfter(now)) {
            return known.credits();
        }
        WorkflowEstimateView quote;
        try {
            quote = runs.quote(film.ownerId(), FilmRunRequests.forPrice(film, key.kind(), key.references()));
        } catch (ResponseStatusException off) {
            LOG.debug("No price while the engine is off: {}", off.getStatusCode());
            return null;
        }
        if (!quote.complete()) {
            return null;
        }
        if (kept.size() >= KEPT_ENTRIES) {
            kept.clear();
        }
        kept.put(key, new Priced(quote.totalCredits(), now));
        return quote.totalCredits();
    }

    private static Film standIn(UUID ownerId, Film.Models models) {
        return new Film(new UUID(0, 0), ownerId, "price", null, "3d", "16:9", models, ScriptRules.RECIPE_VERSION,
                null, Film.ScriptState.WRITING, null, List.of(), null, null, null, null, null, null, null, null, null,
                null, false);
    }
}

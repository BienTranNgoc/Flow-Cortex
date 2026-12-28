package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.FilmSituation.Action;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmSituation.Move;
import com.flowcortex.film.domain.FilmSituation.Offer;
import com.flowcortex.film.domain.FilmSituation.Status;
import com.flowcortex.film.domain.FilmTake.Kind;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What may start next, what a film's status is and what a member may press. */
class FilmSituationTest {

    private final Films film = new Films();

    private FilmSituation now() {
        return FilmSituation.of(film.content(), 100L, 500L);
    }

    @Test
    void itemsStartOneAfterAnotherSheetsPlacesPicturesThenLines() {
        List<Item> started = new ArrayList<>();
        for (FilmSituation next = now(); next.move() == Move.START; next = now()) {
            started.add(next.next());
            film.done(next.next().kind(), next.next().id());
        }

        assertThat(started).containsExactly(new Item(Kind.CHARACTER, film.girl.id()),
                new Item(Kind.PLACE, film.yard.id()), new Item(Kind.PICTURE, film.first.id()),
                new Item(Kind.PICTURE, film.second.id()), new Item(Kind.LINE, film.line.id()),
                new Item(Kind.LINE, film.told.id()));
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).containsExactly(new Offer(Action.SHOOT, 500L));
    }

    @Test
    void anOpenTryIsWaitedFor() {
        film.take(Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.RUNNING, null, null);

        assertThat(now().move()).isEqualTo(Move.WAIT);
        assertThat(now().status()).isEqualTo(Status.DRAFTING);
        assertThat(now().offers()).isEmpty();
    }

    @Test
    void aFailedItemStopsTheFilmAndCanBeResumed() {
        film.take(Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.FAILED, 0L, null);

        assertThat(now().move()).isEqualTo(Move.REST);
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 100L));
    }

    @Test
    void nothingStartsAboveTheAgreedPriceOrWithoutOne() {
        film.ceiling = 99L;
        assertThat(now().move()).isEqualTo(Move.REST);
        assertThat(now().offers()).containsExactly(new Offer(Action.STORYBOARD, 100L));

        film.ceiling = null;
        assertThat(now().offers()).containsExactly(new Offer(Action.STORYBOARD, 100L));

        film.ceiling = 100L;
        assertThat(now().move()).isEqualTo(Move.START);

        film.take(Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.SUCCEEDED, 1L, null);
        assertThat(now().move()).as("what was spent counts against the ceiling").isEqualTo(Move.REST);
    }

    @Test
    void anUnwrittenScriptIsWrittenAndAFailedOneResumedForNothing() {
        film.scriptState = Film.ScriptState.WRITING;
        assertThat(now().move()).isEqualTo(Move.WRITE);
        assertThat(now().status()).isEqualTo(Status.DRAFTING);

        film.scriptState = Film.ScriptState.FAILED;
        assertThat(now().status()).isEqualTo(Status.FAILED);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 0L));
    }

    @Test
    void afterTheShootClipsComeOneAfterAnotherThenTheFinishingRun() {
        film.storyboard();
        film.shootAgreed = 1000L;

        assertThat(now().next()).isEqualTo(new Item(Kind.CLIP, film.first.id()));
        assertThat(now().status()).isEqualTo(Status.SHOOTING);
        film.done(Kind.CLIP, film.first.id());
        assertThat(now().next()).isEqualTo(new Item(Kind.CLIP, film.second.id()));
        film.done(Kind.CLIP, film.second.id());
        assertThat(now().next()).isEqualTo(new Item(Kind.TRACK, film.id));
        assertThat(now().status()).isEqualTo(Status.FINISHING);
        film.done(Kind.TRACK, film.id);
        assertThat(now().next()).isEqualTo(new Item(Kind.CUT, film.id));
        film.done(Kind.CUT, film.id);
        assertThat(now().status()).isEqualTo(Status.DONE);
        assertThat(now().offers()).isEmpty();
    }

    @Test
    void aFailedClipRestsAtTheStoryboardAndAFailedFinishFailsTheFilm() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.take(Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 500L));

        film.done(Kind.CLIP, film.first.id());
        film.done(Kind.CLIP, film.second.id());
        film.done(Kind.TRACK, film.id);
        film.take(Kind.CUT, film.id, 1, FilmTake.Status.FAILED, 0L, null);
        assertThat(now().status()).isEqualTo(Status.FAILED);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 500L));
    }

    @Test
    void anUnknownPriceStartsNothing() {
        FilmSituation unknown = FilmSituation.of(film.content(), null, null);

        assertThat(unknown.move()).isEqualTo(Move.REST);
        assertThat(unknown.offers()).containsExactly(new Offer(Action.STORYBOARD, null));
    }
}

package com.flowcortex.app.film;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Layout;
import com.flowcortex.film.domain.LineHearing;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.LineHearingStore;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The film tables: one film per request key, one winner for every step, and a read that gives back what was saved. */
@Testcontainers
@SpringBootTest
class FilmStoreIT extends AbstractPostgresBootTest {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Autowired
    private FilmStore store;

    @Autowired
    private LineHearingStore hearings;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    // A cached context of another class may run a live job runner over the shared database.
    @BeforeEach
    void holdTheSweep() {
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() + interval '1 day', lease_token = NULL, "
                + "lease_owner = NULL, lease_until = NULL WHERE name = 'film.drive'");
    }

    @AfterEach
    void releaseTheSweep() {
        // Clips and pictures count against limits across all films, and waiting films come before others: no open try
        // and no wait is left for the next test.
        jdbc.update("UPDATE film_take SET status = 'failed', finished_at = now() "
                + "WHERE status IN ('starting', 'running')");
        jdbc.update("UPDATE film_line_hearing SET ended_at = now() WHERE ended_at IS NULL");
        jdbc.update("UPDATE film SET turn_since = NULL");
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() WHERE name = 'film.drive'");
    }

    /** Runs the calls at the same moment, each on its own connection, as two servers would. */
    private static <T> List<T> atOnce(int calls, IntFunction<T> call) throws Exception {
        CountDownLatch ready = new CountDownLatch(calls);
        try (ExecutorService threads = Executors.newFixedThreadPool(calls)) {
            List<Future<T>> results = IntStream.range(0, calls).mapToObj(i -> threads.submit(() -> {
                ready.countDown();
                ready.await();
                return call.apply(i);
            })).toList();
            List<T> values = new ArrayList<>();
            for (Future<T> result : results) {
                values.add(result.get(30, TimeUnit.SECONDS));
            }
            return values;
        }
    }

    private long counted(UUID owner, LocalDate day) {
        return jdbc.queryForList("SELECT count FROM film_script_usage WHERE owner_id = ? AND day = ?", Long.class,
                owner, day).stream().findFirst().orElse(0L);
    }

    private void written(Film.New film) {
        UUID claim = UUID.randomUUID();
        store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60));
        store.saveStoryboard(film.id(), claim, layout(), null, NOW);
    }

    private void failed(Film.New film) {
        UUID claim = UUID.randomUUID();
        store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60));
        store.failScript(film.id(), claim, "writer_busy", NOW);
    }

    @Test
    void startsAtTheSameMomentMakeNoMoreFilmsThanMayBeWritten() throws Exception {
        UUID owner = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 12, 25);

        List<FilmStore.ScriptStart> results = atOnce(5,
                i -> store.insertCounted(film(owner, "k" + i), day, 2, 20));

        assertThat(results).filteredOn(FilmStore.ScriptStart.STARTED::equals).hasSize(2);
        assertThat(results).filteredOn(FilmStore.ScriptStart.AT_ONCE::equals).hasSize(3);
        assertThat(counted(owner, day)).isEqualTo(2);
    }

    @Test
    void theSameKeyAtTheLimitIsNeitherCountedNorRefusedAsAnotherFilm() throws Exception {
        UUID owner = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 12, 25);

        List<FilmStore.ScriptStart> results = atOnce(2, i -> store.insertCounted(film(owner, "same"), day, 1, 20));

        assertThat(results).containsExactlyInAnyOrder(FilmStore.ScriptStart.STARTED, FilmStore.ScriptStart.SKIPPED);
        assertThat(counted(owner, day)).isEqualTo(1);
    }

    @Test
    void theScriptsOfADayAreCountedResumesIncludedAndTheNextDayOpens() {
        UUID owner = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 12, 25);
        Film.New first = film(owner, "a");
        assertThat(store.scriptRoom(owner, day, 1, 2)).isEqualTo(FilmStore.ScriptStart.STARTED);
        assertThat(store.insertCounted(first, day, 5, 2)).isEqualTo(FilmStore.ScriptStart.STARTED);
        assertThat(store.scriptRoom(owner, day, 1, 2)).isEqualTo(FilmStore.ScriptStart.AT_ONCE);
        failed(first);
        assertThat(store.scriptRoom(owner, day, 1, 1)).isEqualTo(FilmStore.ScriptStart.PER_DAY);

        assertThat(store.rewriteCounted(owner, first.id(), day, 5, 2, NOW)).isEqualTo(FilmStore.ScriptStart.STARTED);
        assertThat(store.rewriteCounted(owner, first.id(), day, 5, 3, NOW)).isEqualTo(FilmStore.ScriptStart.SKIPPED);
        assertThat(counted(owner, day)).isEqualTo(2);
        assertThat(store.insertCounted(film(owner, "b"), day, 5, 2)).isEqualTo(FilmStore.ScriptStart.PER_DAY);
        assertThat(store.findIdByRequestKey(owner, "b")).isEmpty();
        assertThat(store.insertCounted(film(owner, "b"), day.plusDays(1), 5, 2))
                .isEqualTo(FilmStore.ScriptStart.STARTED);
    }

    @Test
    void clipsOfAllFilmsShareOneLimit() throws Exception {
        List<Film.New> films = List.of(film(UUID.randomUUID(), "k"), film(UUID.randomUUID(), "k"));
        films.forEach(store::insert);
        List<UUID> items = List.of(UUID.randomUUID(), UUID.randomUUID());
        int limit = openClips() + 1;

        List<Optional<UUID>> taken = atOnce(2,
                i -> takeClip(films.get(i), items.get(i), limit, NOW));

        assertThat(taken).filteredOn(Optional::isPresent).hasSize(1);
        int first = taken.get(0).isPresent() ? 0 : 1;
        store.failStart(taken.get(first).orElseThrow(), "start_lost", NOW);
        assertThat(takeClip(films.get(1 - first), items.get(1 - first), limit, NOW)).isPresent();
    }

    private Optional<UUID> takeClip(Film.New film, UUID item, int atOnce, Instant now) {
        return store.takeTurn(film.id(), FilmTake.Kind.CLIP, item, 1, null, atOnce, now);
    }

    /** Two films that have clips to make; films of other tests of this class wait no more. */
    private List<Film.New> shooting(int count) {
        jdbc.update("UPDATE film SET turn_since = NULL");
        return IntStream.range(0, count).mapToObj(i -> {
            Film.New film = film(UUID.randomUUID(), "k");
            store.insert(film);
            written(film);
            store.markShootStarted(film.ownerId(), film.id(), 1000, seen(film), NOW);
            return film;
        }).toList();
    }

    @Test
    void theFreedPlaceGoesToTheFilmThatWaitsAndTheOneThatHadItGoesToTheBack() {
        List<Film.New> films = shooting(2);
        Film.New a = films.get(0);
        Film.New b = films.get(1);
        int limit = openClips() + 1;
        UUID held = takeClip(a, UUID.randomUUID(), limit, NOW).orElseThrow();
        assertThat(takeClip(b, UUID.randomUUID(), limit, NOW)).isEmpty();
        store.failStart(held, "start_lost", NOW);

        assertThat(takeClip(a, UUID.randomUUID(), limit, NOW.plusSeconds(1))).isEmpty();
        assertThat(takeClip(b, UUID.randomUUID(), limit, NOW.plusSeconds(2))).isPresent();
        assertThat(takeClip(a, UUID.randomUUID(), limit, NOW.plusSeconds(3))).isEmpty();
    }

    @Test
    void freePlacesAreKeptForTheFilmsThatWaitLonger() {
        List<Film.New> films = shooting(3);
        int full = openClips();
        takeClip(films.get(1), UUID.randomUUID(), full, NOW);
        takeClip(films.get(2), UUID.randomUUID(), full, NOW.plusSeconds(1));

        assertThat(takeClip(films.get(0), UUID.randomUUID(), full + 2, NOW.plusSeconds(2))).isEmpty();
        assertThat(takeClip(films.get(2), UUID.randomUUID(), full + 2, NOW.plusSeconds(3))).isPresent();
    }

    @Test
    void aWaitingFilmThatDoesNotAskOrRestsHoldsNobodyUp() {
        List<Film.New> films = shooting(3);
        int full = openClips();
        takeClip(films.get(0), UUID.randomUUID(), full, NOW);

        assertThat(takeClip(films.get(1), UUID.randomUUID(), full + 1, NOW.plusSeconds(61))).isPresent();

        takeClip(films.get(2), UUID.randomUUID(), openClips(), NOW.plusSeconds(62));
        store.rest(films.get(2).id(), store.find(films.get(2).id()).orElseThrow().updatedAt());
        assertThat(store.find(films.get(2).id()).orElseThrow().turnSince()).isNull();
        assertThat(takeClip(films.get(0), UUID.randomUUID(), openClips() + 1, NOW.plusSeconds(63))).isPresent();
    }

    @Test
    void aStartingTryOfThreeMinutesNoLongerHoldsAPlace() {
        List<Film.New> films = shooting(2);
        int full = openClips();
        store.startTake(films.get(0).id(), FilmTake.Kind.CLIP, UUID.randomUUID(), 1, null,
                NOW.minus(3, ChronoUnit.MINUTES)).orElseThrow();

        assertThat(takeClip(films.get(1), UUID.randomUUID(), full + 1, NOW)).isPresent();
    }

    @Test
    void picturesOfSheetsPlacesAndScenesShareOneLimitOfFour() throws Exception {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        jdbc.update("UPDATE film SET turn_since = NULL");
        List<FilmTake.Kind> kinds = List.of(FilmTake.Kind.CHARACTER, FilmTake.Kind.PLACE, FilmTake.Kind.PICTURE);

        List<Optional<UUID>> taken = atOnce(16,
                i -> store.takeTurn(film.id(), kinds.get(i % 3), UUID.randomUUID(), 1, null, 4, NOW));

        assertThat(taken).filteredOn(Optional::isPresent).hasSize(4);
    }

    @Test
    void rendersOfTheFinishingOfAllFilmsShareOneLimit() {
        List<Film.New> films = List.of(film(UUID.randomUUID(), "k"), film(UUID.randomUUID(), "k"));
        films.forEach(store::insert);
        jdbc.update("UPDATE film SET turn_since = NULL");
        int limit = jdbc.queryForObject("SELECT count(*) FROM film_take WHERE item_kind IN ('join', 'mix', 'cut') "
                + "AND status IN ('starting', 'running')", Integer.class) + 1;

        UUID join = store.takeTurn(films.get(0).id(), FilmTake.Kind.JOIN, films.get(0).id(), 1, null, limit, NOW)
                .orElseThrow();
        assertThat(store.takeTurn(films.get(1).id(), FilmTake.Kind.MIX, films.get(1).id(), 1, null, limit, NOW))
                .isEmpty();
        assertThat(store.find(films.get(1).id()).orElseThrow().turnSince()).isEqualTo(NOW);

        store.failStart(join, "start_lost", NOW);
        UUID mix = store.takeTurn(films.get(1).id(), FilmTake.Kind.MIX, films.get(1).id(), 1, null, limit, NOW)
                .orElseThrow();
        store.failStart(mix, "start_lost", NOW);
    }

    @Test
    void noVoiceTrackIsTakenWhileALineIsBeingReadAndNoMixWhileTheTrackIsMade() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID line = store.startTake(film.id(), FilmTake.Kind.LINE, UUID.randomUUID(), 1, null, NOW).orElseThrow();

        assertThat(store.startTake(film.id(), FilmTake.Kind.TRACK, film.id(), 1, null, NOW)).isEmpty();
        assertThat(store.startTake(film.id(), FilmTake.Kind.MIX, film.id(), 1, null, NOW)).isEmpty();

        store.failStart(line, "start_lost", NOW);
        UUID track = store.startTake(film.id(), FilmTake.Kind.TRACK, film.id(), 1, null, NOW).orElseThrow();
        assertThat(store.startTake(film.id(), FilmTake.Kind.MIX, film.id(), 1, null, NOW)).isEmpty();
        store.failStart(track, "start_lost", NOW);
    }

    @Test
    void twoPressesAtOnceAskForOneNewTry() throws Exception {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID take = store.startTake(film.id(), FilmTake.Kind.CLIP, UUID.randomUUID(), 1, null, NOW).orElseThrow();
        store.failStart(take, "start_lost", NOW);

        List<Integer> marked = atOnce(2,
                i -> store.askAgain(film.id(), true, null, List.of(after(take, FilmTake.Status.FAILED, null)), NOW));

        assertThat(marked).containsExactlyInAnyOrder(0, 1);
        assertThat(store.content(store.find(film.id()).orElseThrow()).takes()).singleElement()
                .satisfies(found -> assertThat(found.again()).isTrue());
    }

    @Test
    void aClipFoundToHaveSucceededAfterThePressReadItIsNotShotAgain() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID take = store.startTake(film.id(), FilmTake.Kind.CLIP, UUID.randomUUID(), 1, null, NOW).orElseThrow();
        store.failStart(take, "start_lost", NOW);
        // The start that was given up had a run after all.
        store.takeRunning(take, UUID.randomUUID(), NOW);
        store.settleTake(take, FilmTake.Settled.succeeded(new FilmTake.Output("media", "k/clip.mp4", "video/mp4"),
                4000, 5L), NOW);

        assertThat(store.askAgain(film.id(), true, null, List.of(after(take, FilmTake.Status.FAILED, null)), NOW))
                .isZero();

        assertThat(takes(film)).singleElement().satisfies(found -> assertThat(found.again()).isFalse());
    }

    private static FilmStore.Wish after(UUID take, FilmTake.Status saw, FilmTake.With asked) {
        return new FilmStore.Wish(take, saw, asked);
    }

    private int openClips() {
        return jdbc.queryForObject("SELECT count(*) FROM film_take WHERE item_kind = 'clip' "
                + "AND status IN ('starting', 'running') AND created_at > now() - interval '1 hour'", Integer.class);
    }

    @Test
    void aClipLeftOpenForHoursNoLongerHoldsAPlace() {
        Film.New stuck = film(UUID.randomUUID(), "k");
        Film.New next = film(UUID.randomUUID(), "k");
        store.insert(stuck);
        store.insert(next);
        store.startTake(stuck.id(), FilmTake.Kind.CLIP, UUID.randomUUID(), 1, null, NOW.minus(2, ChronoUnit.HOURS))
                .orElseThrow();

        assertThat(takeClip(next, UUID.randomUUID(), openClips() + 1, NOW)).isPresent();
    }

    @Test
    void aTryTakenAfterTheFilmWasReadKeepsItFromResting() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        written(film);
        Instant seen = store.find(film.id()).orElseThrow().updatedAt();
        UUID item = UUID.randomUUID();
        UUID take = store.startTake(film.id(), FilmTake.Kind.CHARACTER, item, 1, null, NOW.plusSeconds(1))
                .orElseThrow();
        // Ended again before the rest arrives: only the touched film row can tell.
        store.failStart(take, "start_lost", NOW.plusSeconds(1));

        store.rest(film.id(), seen);
        assertThat(store.findMoving(10_000, NOW)).contains(film.id());

        // A take that inserts nothing leaves the film as it was.
        Instant touched = store.find(film.id()).orElseThrow().updatedAt();
        assertThat(store.startTake(film.id(), FilmTake.Kind.CHARACTER, item, 1, null, NOW.plusSeconds(2))).isEmpty();
        assertThat(store.find(film.id()).orElseThrow().updatedAt()).isEqualTo(touched);

        store.rest(film.id(), touched);
        store.startTake(film.id(), FilmTake.Kind.CHARACTER, item, 2, null, NOW.plusSeconds(3)).orElseThrow();
        assertThat(store.findMoving(10_000, NOW)).contains(film.id());
    }

    @Test
    void theOwnersMusicKeepsItsIdWhenItIsGone() {
        Film.New plain = film(UUID.randomUUID(), "plain");
        UUID music = UUID.randomUUID();
        Film.New scored = new Film.New(UUID.randomUUID(), plain.ownerId(), "scored", plain.givenInput(),
                plain.input(), plain.style(), plain.frame(), plain.models(), 2, 50L, NOW, List.of(), null, music);
        store.insert(plain);
        store.insert(scored);
        assertThat(store.find(plain.id()).orElseThrow().ownMusic()).isNull();
        assertThat(store.find(scored.id()).orElseThrow().ownMusicToPlay()).isEqualTo(music);

        store.loseOwnMusic(plain.id());
        store.loseOwnMusic(scored.id());

        assertThat(store.find(plain.id()).orElseThrow().ownMusicGone()).isFalse();
        assertThat(store.find(scored.id()).orElseThrow().ownMusic()).isEqualTo(music);
        assertThat(store.find(scored.id()).orElseThrow().ownMusicToPlay()).isNull();
    }

    @Test
    void aFilmWithAnOpenTryDoesNotRest() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        written(film);
        UUID take = store.startTake(film.id(), FilmTake.Kind.CHARACTER, UUID.randomUUID(), 1, null, NOW).orElseThrow();

        store.rest(film.id(), store.find(film.id()).orElseThrow().updatedAt());
        assertThat(store.findMoving(10_000, NOW)).contains(film.id());

        store.failStart(take, "start_lost", NOW);
        store.rest(film.id(), store.find(film.id()).orElseThrow().updatedAt());
        assertThat(store.findMoving(10_000, NOW)).doesNotContain(film.id());
    }

    private static Film.New film(UUID owner, String key) {
        return film(owner, key, NOW);
    }

    private static Film.New film(UUID owner, String key, Instant createdAt) {
        return new Film.New(UUID.randomUUID(), owner, key, "{\"story\":\"s\"}", new Film.Input("s", "", null, null),
                "3d", "16:9", new Film.Models("image", "clip", "720p", "voice"), 1, 50L, createdAt);
    }

    private Film.New writtenAt(UUID owner, String key, Instant createdAt) {
        Film.New film = film(owner, key, createdAt);
        assertThat(store.insert(film)).isTrue();
        written(film);
        return film;
    }

    @Test
    void theListHoldsExactlyTheMembersFilmsOutsideTheTrashNewestFirstEachWithItsOwnParts() {
        UUID owner = UUID.randomUUID();
        // Stored oldest first, so that only the order asked for gives the newest first.
        Film.New older = writtenAt(owner, "older", NOW.minusSeconds(60));
        Film.New newer = writtenAt(owner, "newer", NOW.minusSeconds(30));
        Film.New trashed = writtenAt(owner, "trashed", NOW);
        Film.New foreign = writtenAt(UUID.randomUUID(), "foreign", NOW);
        store.trash(owner, trashed.id(), NOW.plusSeconds(1));

        List<Film.Content> listed = store.readNewest(owner, 24);

        assertThat(listed).containsExactly(store.read(newer.id()).orElseThrow(),
                store.read(older.id()).orElseThrow());
        assertThat(store.readNewest(owner, 1)).extracting(content -> content.film().id())
                .containsExactly(newer.id());
        assertThat(store.readNewest(foreign.ownerId(), 24)).extracting(content -> content.film().id())
                .containsExactly(foreign.id());
    }

    @Test
    void samplesAreReadInTheOrderTheyWereMarkedAndWithoutThoseInTheTrash() {
        UUID owner = UUID.randomUUID();
        Film.New second = writtenAt(owner, "second", NOW);
        Film.New first = writtenAt(owner, "first", NOW);
        Film.New trashed = writtenAt(owner, "trashed", NOW);
        store.markSample(first.id(), owner, "First", NOW.minusSeconds(20));
        store.markSample(second.id(), owner, "Second", NOW.minusSeconds(10));
        store.markSample(trashed.id(), owner, "Trashed", NOW.minusSeconds(30));
        store.trash(owner, trashed.id(), NOW);
        // Marked once more it keeps its place.
        store.markSample(first.id(), owner, "First again", NOW);

        try {
            // Films of other classes may be samples too.
            assertThat(store.readSamples(10_000))
                    .filteredOn(sample -> sample.content().film().ownerId().equals(owner))
                    .extracting(FilmStore.Sample::name).containsExactly("First again", "Second");
        } finally {
            store.unmarkSample(first.id());
            store.unmarkSample(second.id());
        }
    }

    private static Layout layout() {
        Film.Cast girl = new Film.Cast(UUID.randomUUID(), 1, "girl", "Na", "look", "v1");
        Film.Place yard = new Film.Place(UUID.randomUUID(), 1, "yard", "Sân", "look");
        Film.Scene scene = new Film.Scene(UUID.randomUUID(), 1, yard.id(), 5, "night", "summary", "picture",
                "motion", List.of(girl.id()));
        Film.Line line = new Film.Line(UUID.randomUUID(), scene.id(), 1, girl.id(), "Dạ.", "");
        return new Layout("Title", null, List.of("a claim"), "{}", List.of(girl), List.of(yard), List.of(scene),
                List.of(line));
    }

    private String title(Film.New film) {
        return store.find(film.id()).orElseThrow().title();
    }

    @Test
    void twoScriptsWithOneTitleStoredAtTheSameMomentGetTwoNames() throws Exception {
        UUID owner = UUID.randomUUID();
        List<Film.New> films = List.of(film(owner, "a"), film(owner, "b"));
        films.forEach(store::insert);

        atOnce(2, i -> {
            written(films.get(i));
            return true;
        });

        assertThat(films).extracting(this::title).containsExactlyInAnyOrder("Title", "Title (2)");
    }

    @Test
    void aNameTheOwnerGaveStaysWhenTheScriptIsWritten() {
        UUID owner = UUID.randomUUID();
        Film.New film = film(owner, "k");
        store.insert(film);
        failed(film);

        assertThat(store.rename(owner, film.id(), "Mine")).isTrue();
        assertThat(store.rewriteScript(film.id(), NOW.plusSeconds(1))).isTrue();
        written(film);

        assertThat(title(film)).isEqualTo("Mine");
        assertThat(store.rename(UUID.randomUUID(), film.id(), "Theirs")).isFalse();
    }

    @Test
    void aFilmInTheTrashTakesNoTryAndNoAgreementAndItsScriptIsNotStored() {
        UUID owner = UUID.randomUUID();
        Film.New film = film(owner, "k");
        store.insert(film);
        UUID claim = UUID.randomUUID();
        store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60));

        assertThat(store.trash(owner, film.id(), NOW.plusSeconds(1))).contains("");
        assertThat(store.trash(owner, film.id(), NOW.plusSeconds(2))).isEmpty();
        assertThat(store.saveStoryboard(film.id(), claim, layout(), null, NOW.plusSeconds(2))).isFalse();
        assertThat(store.startTake(film.id(), FilmTake.Kind.CHARACTER, UUID.randomUUID(), 1,
                new FilmTake.With(null, null, null), NOW.plusSeconds(2))).isEmpty();
        assertThat(store.agree(film.id(), false, 10, NOW.plusSeconds(2))).isFalse();
        assertThat(store.rewriteScript(film.id(), NOW.plusSeconds(2))).isFalse();

        assertThat(store.restore(owner, film.id(), NOW.plusSeconds(3))).isTrue();
        Film back = store.find(film.id()).orElseThrow();
        assertThat(back.deletedAt()).isNull();
        assertThat(back.ceilingCredits()).isNull();
        assertThat(back.failureCode()).isEqualTo("film_deleted");
    }

    @Test
    void ofTwoServersThatClaimAScriptAtTheSameMomentOneWritesIt() throws Exception {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        List<UUID> claims = List.of(UUID.randomUUID(), UUID.randomUUID());

        List<OptionalInt> won = atOnce(2,
                i -> store.claimWriting(film.id(), claims.get(i), NOW, NOW.minusSeconds(60)));

        assertThat(won).containsExactlyInAnyOrder(OptionalInt.of(1), OptionalInt.empty());
        int winner = won.getFirst().isPresent() ? 0 : 1;
        assertThat(store.saveStoryboard(film.id(), claims.get(1 - winner), layout(), null, NOW)).isFalse();
        assertThat(store.saveStoryboard(film.id(), claims.get(winner), layout(), null, NOW)).isTrue();
    }

    @Test
    void aFilmWithAnUnsettledTryIsNotPurged() {
        UUID owner = UUID.randomUUID();
        Film.New film = film(owner, "k");
        store.insert(film);
        written(film);
        UUID take = store.startTake(film.id(), FilmTake.Kind.CHARACTER, UUID.randomUUID(), 1,
                new FilmTake.With(null, null, null), NOW.plusSeconds(1)).orElseThrow();
        store.trash(owner, film.id(), NOW.plusSeconds(2));

        assertThat(store.purge(owner, film.id())).isEqualTo(FilmStore.Purge.UNSETTLED);
        store.failStart(take, "film_deleted", NOW.plusSeconds(3));
        assertThat(store.purge(owner, film.id())).isEqualTo(FilmStore.Purge.PURGED);
        assertThat(store.purge(owner, film.id())).isEqualTo(FilmStore.Purge.GONE);
    }

    @Test
    void oneRequestKeyMakesOneFilmForItsOwnerOnly() {
        UUID owner = UUID.randomUUID();
        Film.New first = film(owner, "k");

        assertThat(store.insert(first)).isTrue();
        assertThat(store.insert(film(owner, "k"))).isFalse();
        assertThat(store.findIdByRequestKey(owner, "k")).contains(first.id());
        assertThat(store.insert(film(UUID.randomUUID(), "k"))).isTrue();
    }

    @Test
    void oneClaimWritesTheStoryboardAndItReadsBack() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID claim = UUID.randomUUID();
        Layout layout = layout();

        assertThat(store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60))).hasValue(1);
        assertThat(store.claimWriting(film.id(), UUID.randomUUID(), NOW, NOW.minusSeconds(60))).isEmpty();
        store.releaseWriting(film.id(), claim, true, NOW);
        assertThat(store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60))).hasValue(1);
        store.releaseWriting(film.id(), claim, false, NOW);
        assertThat(store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60))).hasValue(2);
        assertThat(store.saveStoryboard(film.id(), UUID.randomUUID(), layout, "calm-a", NOW)).isFalse();
        assertThat(store.saveStoryboard(film.id(), claim, layout, "calm-a", NOW)).isTrue();
        assertThat(store.saveStoryboard(film.id(), claim, layout, "sad-a", NOW)).isFalse();
        assertThat(store.failScript(film.id(), claim, "late", NOW)).isFalse();

        Film.Content content = store.content(store.find(film.id()).orElseThrow());
        assertThat(content.film().musicTrack()).isEqualTo("calm-a");
        store.dropMusic(film.id(), "sad-a");
        assertThat(store.find(film.id()).orElseThrow().musicTrack()).isEqualTo("calm-a");
        store.dropMusic(film.id(), "calm-a");
        assertThat(store.find(film.id()).orElseThrow().musicTrack()).isNull();
        assertThat(content.film().title()).isEqualTo("Title");
        assertThat(content.film().models()).isEqualTo(film.models());
        assertThat(content.film().leftOut()).containsExactly("a claim");
        assertThat(content.characters()).isEqualTo(layout.characters());
        assertThat(content.places()).isEqualTo(layout.places());
        assertThat(content.scenes()).isEqualTo(layout.scenes());
        assertThat(content.lines()).isEqualTo(layout.lines());
        assertThat(store.markShootStarted(UUID.randomUUID(), film.id(), 9, seen(film), NOW)).isFalse();
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 9, seen(film), NOW)).isTrue();
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 9, seen(film), NOW)).isFalse();
    }

    @Test
    void anItemHasOneOpenTryAndEachTryNumberOnce() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID item = UUID.randomUUID();
        FilmTake.Kind clip = FilmTake.Kind.CLIP;

        UUID take = store.startTake(film.id(), clip, item, 1, null, NOW).orElseThrow();
        assertThat(store.startTake(film.id(), clip, item, 1, null, NOW)).isEmpty();
        assertThat(store.startTake(film.id(), clip, item, 2, null, NOW)).isEmpty();
        assertThat(store.takeRunning(take, UUID.randomUUID(), NOW)).isTrue();
        assertThat(store.takeRunning(take, UUID.randomUUID(), NOW)).isFalse();
        assertThat(store.failStart(take, "late", NOW)).as("a try with a run is settled from it").isFalse();
        FilmTake.Settled failed = FilmTake.Settled.failed("provider_error", "message", 0L);
        assertThat(store.settleTake(take, failed, NOW)).isTrue();
        assertThat(store.settleTake(take, failed, NOW)).isFalse();
        assertThat(store.startTake(film.id(), clip, item, 1, null, NOW)).isEmpty();
        assertThat(store.startTake(film.id(), clip, item, 2, null, NOW)).isPresent();
        assertThat(store.content(store.find(film.id()).orElseThrow()).takes()).hasSize(2);
    }

    @Test
    void aRunStartedForATryAlreadyGivenUpIsStillRecordedAndSettled() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID item = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        UUID take = store.startTake(film.id(), FilmTake.Kind.LINE, item, 1, null, NOW).orElseThrow();
        assertThat(store.failStart(take, "insufficient_credits", NOW)).isTrue();

        assertThat(store.takeRunning(take, run, NOW)).isTrue();
        assertThat(store.content(store.find(film.id()).orElseThrow()).takes()).singleElement()
                .satisfies(found -> assertThat(found.status()).isEqualTo(FilmTake.Status.RUNNING));

        // With a newer try open the old one cannot be reopened, but its run is still settled.
        UUID second = store.startTake(film.id(), FilmTake.Kind.PICTURE, item, 1, null, NOW).orElseThrow();
        store.failStart(second, "start_lost", NOW);
        store.startTake(film.id(), FilmTake.Kind.PICTURE, item, 2, null, NOW).orElseThrow();
        assertThat(store.takeRunning(second, run, NOW)).isTrue();
        assertThat(store.settleTake(second, FilmTake.Settled.failed("run_failed", null, 5L), NOW)).isTrue();
        assertThat(store.settleTake(second, FilmTake.Settled.failed("run_failed", null, 5L), NOW)).isFalse();
    }

    private Instant seen(Film.New film) {
        return store.find(film.id()).orElseThrow().updatedAt();
    }

    private Film.New writtenFilm() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        written(film);
        return film;
    }

    /** A made line: its first try, succeeded. */
    private UUID made(Film.New film, UUID item) {
        UUID take = store.startTake(film.id(), FilmTake.Kind.LINE, item, 1,
                new FilmTake.With("Dạ.", "v1", null), NOW).orElseThrow();
        store.takeRunning(take, UUID.randomUUID(), NOW);
        store.settleTake(take, FilmTake.Settled.succeeded(new FilmTake.Output("media", "k/speech.wav", "audio/wav"),
                1500, 1L), NOW);
        return take;
    }

    private List<FilmTake> takes(Film.New film) {
        return store.read(film.id()).orElseThrow().takes();
    }

    @Test
    void aChangeStoredAfterTheShootPressReadTheFilmLeavesNoMarkAndKeepsItsValues() {
        Film.New film = writtenFilm();
        UUID take = made(film, UUID.randomUUID());
        Instant read = seen(film);
        FilmTake.With asked = new FilmTake.With("Vâng ạ.", "v2", null);

        assertThat(store.change(film.id(), 60L, read, List.of(after(take, FilmTake.Status.SUCCEEDED, asked)),
                NOW.plusSeconds(5))).isTrue();

        assertThat(store.markShootStarted(film.ownerId(), film.id(), 9, read, NOW.plusSeconds(6))).isFalse();
        assertThat(store.find(film.id()).orElseThrow().shootStartedAt()).isNull();
        assertThat(store.find(film.id()).orElseThrow().ceilingCredits()).isEqualTo(60L);
        assertThat(takes(film)).singleElement().satisfies(found -> {
            assertThat(found.again()).isTrue();
            assertThat(found.madeWith()).isEqualTo(new FilmTake.With("Dạ.", "v1", null));
            assertThat(found.asked()).isEqualTo(asked);
        });
    }

    @Test
    void ofAShootAndAChangeDecidedOnTheSameReadingOneWins() throws Exception {
        Film.New film = writtenFilm();
        UUID take = made(film, UUID.randomUUID());
        Instant read = seen(film);

        List<Boolean> won = atOnce(2, i -> i == 0
                ? store.markShootStarted(film.ownerId(), film.id(), 9, read, NOW.plusSeconds(5))
                : store.change(film.id(), 60L, read, List.of(after(take, FilmTake.Status.SUCCEEDED, null)), NOW.plusSeconds(6)));

        assertThat(won).containsExactlyInAnyOrder(true, false);
        assertThat(takes(film).getFirst().again())
                .isEqualTo(store.find(film.id()).orElseThrow().shootStartedAt() == null);
    }

    @Test
    void aChangeOfAnItemAlreadyWishedStoresNothing() {
        Film.New film = writtenFilm();
        UUID take = made(film, UUID.randomUUID());
        store.change(film.id(), 60L, seen(film), List.of(after(take, FilmTake.Status.SUCCEEDED, null)), NOW.plusSeconds(1));

        assertThat(store.change(film.id(), 70L, seen(film), List.of(after(take, FilmTake.Status.SUCCEEDED, null)),
                NOW.plusSeconds(2))).isFalse();

        assertThat(store.find(film.id()).orElseThrow().ceilingCredits()).isEqualTo(60L);
        assertThat(seen(film)).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    void aChangeLeavesAWaitingFilmItsPlaceInTheQueue() {
        Film.New film = writtenFilm();
        UUID take = made(film, UUID.randomUUID());
        jdbc.update("UPDATE film SET turn_since = ? WHERE id = ?", java.sql.Timestamp.from(NOW), film.id());

        assertThat(store.change(film.id(), 60L, seen(film), List.of(after(take, FilmTake.Status.SUCCEEDED, null)),
                NOW.plusSeconds(1))).isTrue();

        assertThat(store.find(film.id()).orElseThrow().turnSince()).isEqualTo(NOW);
    }

    @Test
    void aFilmIsReadWithItsTotalAndItsWishesOfOneMoment() throws Exception {
        Film.New film = writtenFilm();
        UUID take = made(film, UUID.randomUUID());
        TransactionTemplate press = new TransactionTemplate(transactions);
        AtomicBoolean reading = new AtomicBoolean(true);

        // The writer goes on for as long as the film is read, so that many readings have a press in their middle.
        List<Integer> torn = atOnce(2, i -> {
            if (i == 0) {
                for (long total = 1; reading.get(); total++) {
                    long now = total;
                    press.executeWithoutResult(status -> {
                        jdbc.update("UPDATE film SET ceiling_credits = ? WHERE id = ?", now, film.id());
                        jdbc.update("UPDATE film_take SET asked = jsonb_build_object('words', ?::text) WHERE id = ?",
                                String.valueOf(now), take);
                    });
                }
                return 0;
            }
            try {
                return (int) IntStream.range(0, 500).mapToObj(round -> store.read(film.id()).orElseThrow())
                        .filter(read -> read.takes().getFirst().asked() != null)
                        .filter(read -> !read.takes().getFirst().asked().words()
                                .equals(String.valueOf(read.film().ceilingCredits())))
                        .count();
            } finally {
                reading.set(false);
            }
        });

        assertThat(torn).containsOnly(0);
    }

    @Test
    void aStopForCreditsGivesUpTheOtherWishesOnMadeItems() {
        Film.New film = writtenFilm();
        UUID firstItem = UUID.randomUUID();
        UUID first = made(film, firstItem);
        UUID second = made(film, UUID.randomUUID());
        store.change(film.id(), 60L, seen(film), List.of(after(first, FilmTake.Status.SUCCEEDED, null),
                after(second, FilmTake.Status.SUCCEEDED, new FilmTake.With("Vâng ạ.", "v1", null))), NOW.plusSeconds(1));
        UUID again = store.startTake(film.id(), FilmTake.Kind.LINE, firstItem, 2, null, NOW.plusSeconds(2))
                .orElseThrow();

        assertThat(store.failStart(again, "insufficient_credits", NOW.plusSeconds(3))).isTrue();

        assertThat(takes(film)).noneMatch(FilmTake::again).allMatch(found -> found.asked() == null);
        assertThat(seen(film)).isEqualTo(NOW.plusSeconds(3));
    }

    /** Two scenes that share nothing: a girl in the yard and a boy in the house. */
    private record TwoScenes(Film.New film, UUID girl, UUID first, UUID second) {
    }

    private TwoScenes twoScenes() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        Film.Cast girl = new Film.Cast(UUID.randomUUID(), 1, "girl", "Na", "look", "v1");
        Film.Cast boy = new Film.Cast(UUID.randomUUID(), 2, "boy", "Bi", "look", "v2");
        Film.Place yard = new Film.Place(UUID.randomUUID(), 1, "yard", "Sân", "look");
        Film.Place house = new Film.Place(UUID.randomUUID(), 2, "house", "Nhà", "look");
        Film.Scene first = new Film.Scene(UUID.randomUUID(), 1, yard.id(), 5, "night", "summary", "picture",
                "motion", List.of(girl.id()));
        Film.Scene second = new Film.Scene(UUID.randomUUID(), 2, house.id(), 5, "night", "summary", "picture",
                "motion", List.of(boy.id()));
        UUID claim = UUID.randomUUID();
        store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60));
        store.saveStoryboard(film.id(), claim, new Layout("Title", null, List.of(), "{}", List.of(girl, boy),
                List.of(yard, house), List.of(first, second), List.of()), null, NOW);
        return new TwoScenes(film, girl.id(), first.id(), second.id());
    }

    private UUID madeImage(Film.New film, FilmTake.Kind kind, UUID item) {
        UUID take = store.startTake(film.id(), kind, item, 1, null, NOW).orElseThrow();
        store.takeRunning(take, UUID.randomUUID(), NOW);
        store.settleTake(take, FilmTake.Settled.succeeded(new FilmTake.Output("media", "k/image-1.png", "image/png"),
                null, 1L), NOW);
        return take;
    }

    private FilmTake found(Film.New film, UUID take) {
        return takes(film).stream().filter(it -> it.id().equals(take)).findFirst().orElseThrow();
    }

    @Test
    void aFailedSheetTakesTheWishesOfItsPicturesWithItAndLeavesTheOthers() {
        TwoScenes scenes = twoScenes();
        Film.New film = scenes.film();
        UUID sheet = madeImage(film, FilmTake.Kind.CHARACTER, scenes.girl());
        UUID first = madeImage(film, FilmTake.Kind.PICTURE, scenes.first());
        UUID second = madeImage(film, FilmTake.Kind.PICTURE, scenes.second());
        assertThat(store.change(film.id(), 60L, seen(film), List.of(after(sheet, FilmTake.Status.SUCCEEDED, null),
                after(first, FilmTake.Status.SUCCEEDED, null), after(second, FilmTake.Status.SUCCEEDED, null)),
                NOW.plusSeconds(1))).isTrue();

        // No picture is taken while its sheet is wished for or being drawn.
        assertThat(store.startTake(film.id(), FilmTake.Kind.PICTURE, scenes.first(), 2, null, NOW.plusSeconds(2)))
                .isEmpty();
        UUID again = store.startTake(film.id(), FilmTake.Kind.CHARACTER, scenes.girl(), 2, null, NOW.plusSeconds(3))
                .orElseThrow();
        assertThat(store.startTake(film.id(), FilmTake.Kind.PICTURE, scenes.first(), 2, null, NOW.plusSeconds(4)))
                .isEmpty();
        assertThat(store.failStart(again, "image_refused", NOW.plusSeconds(5))).isTrue();

        assertThat(found(film, first).again()).isFalse();
        assertThat(found(film, second).again()).isTrue();
        assertThat(seen(film)).isEqualTo(NOW.plusSeconds(5));
    }

    @Test
    void noClipIsTakenWhileItsPictureIsToBeDrawnAndAShotFilmIsChangedOnlyAsOne() {
        TwoScenes scenes = twoScenes();
        Film.New film = scenes.film();
        UUID picture = madeImage(film, FilmTake.Kind.PICTURE, scenes.first());
        List<FilmStore.Wish> wish = List.of(after(picture, FilmTake.Status.SUCCEEDED, null));
        assertThat(store.changeShot(film.id(), 70L, seen(film), wish, NOW.plusSeconds(1))).isFalse();
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 9, seen(film), NOW.plusSeconds(2))).isTrue();
        assertThat(store.change(film.id(), 70L, seen(film), wish, NOW.plusSeconds(3))).isFalse();

        assertThat(store.changeShot(film.id(), 70L, seen(film), wish, NOW.plusSeconds(4))).isTrue();

        Film shot = store.find(film.id()).orElseThrow();
        assertThat(shot.shootAgreedCredits()).isEqualTo(9L);
        assertThat(shot.shootStartedAt()).isEqualTo(NOW.plusSeconds(2));
        assertThat(shot.ceilingCredits()).isEqualTo(70L);
        assertThat(store.startTake(film.id(), FilmTake.Kind.CLIP, scenes.first(), 1, null, NOW.plusSeconds(5)))
                .isEmpty();
        assertThat(store.startTake(film.id(), FilmTake.Kind.CLIP, scenes.second(), 1, null, NOW.plusSeconds(6)))
                .isPresent();
    }

    private static final FilmTake.With TRIED = new FilmTake.With(null, null, "a red coat", null, null, true);

    @Test
    void aPreviewIsStoredAsOneAndEveryOtherTryWithoutTheKeyAnOlderServerCannotRead() {
        TwoScenes scenes = twoScenes();
        Film.New film = scenes.film();
        UUID picture = madeImage(film, FilmTake.Kind.PICTURE, scenes.first());
        store.markShootStarted(film.ownerId(), film.id(), 9, seen(film), NOW.plusSeconds(1));

        assertThat(store.changeShot(film.id(), 70L, seen(film),
                List.of(after(picture, FilmTake.Status.SUCCEEDED, TRIED)), NOW.plusSeconds(2))).isTrue();
        assertThat(found(film, picture).asked()).isEqualTo(TRIED);
        UUID preview = store.startTake(film.id(), FilmTake.Kind.PICTURE, scenes.first(), 2,
                new FilmTake.With(null, null, "a red coat", null, List.of(picture), true), NOW.plusSeconds(3))
                .orElseThrow();
        UUID line = store.startTake(film.id(), FilmTake.Kind.LINE, UUID.randomUUID(), 1,
                new FilmTake.With("Vâng ạ.", "v1", null), NOW.plusSeconds(4)).orElseThrow();

        assertThat(found(film, preview).preview()).isTrue();
        assertThat(found(film, line).preview()).isFalse();
        assertThat(jdbc.queryForObject("SELECT made_with::text FROM film_take WHERE id = ?", String.class, line))
                .doesNotContain("preview");
    }

    @Test
    void twoChangesOfOneSceneDecidedOnOneReadingAskForOnePreview() throws Exception {
        TwoScenes scenes = twoScenes();
        Film.New film = scenes.film();
        UUID picture = madeImage(film, FilmTake.Kind.PICTURE, scenes.first());
        store.markShootStarted(film.ownerId(), film.id(), 9, seen(film), NOW.plusSeconds(1));
        Instant read = seen(film);

        List<Boolean> won = atOnce(2, i -> store.changeShot(film.id(), 70L, read,
                List.of(after(picture, FilmTake.Status.SUCCEEDED, TRIED)), NOW.plusSeconds(5 + i)));
        assertThat(won).containsExactlyInAnyOrder(true, false);
        List<Optional<UUID>> taken = atOnce(2, i -> store.startTake(film.id(), FilmTake.Kind.PICTURE,
                scenes.first(), 2, TRIED, NOW.plusSeconds(8)));

        assertThat(taken).filteredOn(Optional::isPresent).hasSize(1);
        assertThat(takes(film)).filteredOn(take -> take.kind() == FilmTake.Kind.PICTURE).hasSize(2);
    }

    @Test
    void aFailedSheetOfALookAfterTheShootTakesItsPreviewsWithItAndADeletionTheRest() {
        TwoScenes scenes = twoScenes();
        Film.New film = scenes.film();
        UUID sheet = madeImage(film, FilmTake.Kind.CHARACTER, scenes.girl());
        UUID first = madeImage(film, FilmTake.Kind.PICTURE, scenes.first());
        UUID second = madeImage(film, FilmTake.Kind.PICTURE, scenes.second());
        store.markShootStarted(film.ownerId(), film.id(), 9, seen(film), NOW.plusSeconds(1));
        assertThat(store.changeShot(film.id(), 60L, seen(film), List.of(
                after(sheet, FilmTake.Status.SUCCEEDED, new FilmTake.With(null, null, "a red coat")),
                after(first, FilmTake.Status.SUCCEEDED, TRIED), after(second, FilmTake.Status.SUCCEEDED, TRIED)),
                NOW.plusSeconds(2))).isTrue();
        assertThat(store.startTake(film.id(), FilmTake.Kind.PICTURE, scenes.first(), 2, TRIED, NOW.plusSeconds(3)))
                .as("the sheet comes first").isEmpty();
        UUID again = store.startTake(film.id(), FilmTake.Kind.CHARACTER, scenes.girl(), 2, null, NOW.plusSeconds(3))
                .orElseThrow();

        store.failStart(again, "image_refused", NOW.plusSeconds(4));

        assertThat(found(film, first).again()).isFalse();
        assertThat(found(film, first).asked()).isNull();
        assertThat(found(film, second).again()).as("another scene keeps its own").isTrue();
        store.trash(film.ownerId(), film.id(), NOW.plusSeconds(5));
        assertThat(store.restore(film.ownerId(), film.id(), NOW.plusSeconds(6))).isTrue();
        assertThat(takes(film)).noneMatch(FilmTake::again).allMatch(take -> take.asked() == null);
    }

    private UUID madeStep(Film.New film, FilmTake.Kind kind) {
        UUID take = store.startTake(film.id(), kind, film.id(), 1, null, NOW).orElseThrow();
        store.takeRunning(take, UUID.randomUUID(), NOW);
        store.settleTake(take, FilmTake.Settled.succeeded(new FilmTake.Output("media", "k/video.mp4", "video/mp4"),
                null, 50L), NOW);
        return take;
    }

    /** A shot film whose finishing was made once: its voice track, join, mix and cut. */
    private record Finished(Film.New film, UUID line, UUID track, UUID join, UUID mix, UUID cut) {

        List<FilmStore.Wish> rebuild() {
            return List.of(after(track, FilmTake.Status.SUCCEEDED, null), after(mix, FilmTake.Status.SUCCEEDED, null),
                    after(cut, FilmTake.Status.SUCCEEDED, null));
        }
    }

    private Finished finished() {
        Film.New film = writtenFilm();
        UUID line = made(film, UUID.randomUUID());
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 200, seen(film), NOW.plusSeconds(1))).isTrue();
        return new Finished(film, line, madeStep(film, FilmTake.Kind.TRACK), madeStep(film, FilmTake.Kind.JOIN),
                madeStep(film, FilmTake.Kind.MIX), madeStep(film, FilmTake.Kind.CUT));
    }

    @Test
    void aFailedStepOfARebuildEndsTheWishesOfTheLaterStepsAndTouchesTheFilm() {
        Finished made = finished();
        Film.New film = made.film();
        assertThat(store.changeShoot(film.id(), 350, seen(film), made.rebuild(), NOW.plusSeconds(1))).isTrue();
        UUID again = store.startTake(film.id(), FilmTake.Kind.TRACK, film.id(), 2, null, NOW.plusSeconds(2))
                .orElseThrow();
        store.takeRunning(again, UUID.randomUUID(), NOW.plusSeconds(3));

        assertThat(store.settleTake(again, FilmTake.Settled.failed("run_timeout", null, 0L), NOW.plusSeconds(4)))
                .isTrue();

        assertThat(takes(film)).filteredOn(take -> take.kind().ofShoot()).hasSize(5).noneMatch(FilmTake::again);
        assertThat(seen(film)).as("a press decided before decides again").isEqualTo(NOW.plusSeconds(4));
    }

    @Test
    void aStepThatWasNeverMadeKeepsItsWishWhenAnotherOneFails() {
        Film.New film = writtenFilm();
        UUID track = madeStep(film, FilmTake.Kind.TRACK);
        UUID mix = store.startTake(film.id(), FilmTake.Kind.MIX, film.id(), 1, null, NOW).orElseThrow();
        store.failStart(mix, "run_timeout", NOW);
        store.askAgain(film.id(), true, null, List.of(after(mix, FilmTake.Status.FAILED, null)), NOW);
        UUID join = store.startTake(film.id(), FilmTake.Kind.JOIN, film.id(), 1, null, NOW).orElseThrow();

        store.failStart(join, "run_timeout", NOW);

        assertThat(found(film, mix).again()).isTrue();
        assertThat(found(film, track).again()).isFalse();
    }

    @Test
    void theCaptionsAreNotTakenWhileTheMixIsWishedOrMadeAlsoFromAnotherServer() throws Exception {
        Finished made = finished();
        Film.New film = made.film();
        assertThat(store.changeShoot(film.id(), 300, seen(film),
                List.of(after(made.mix(), FilmTake.Status.SUCCEEDED, null),
                        after(made.cut(), FilmTake.Status.SUCCEEDED, null)), NOW.plusSeconds(1))).isTrue();

        List<Optional<UUID>> taken = atOnce(2, i -> store.startTake(film.id(),
                i == 0 ? FilmTake.Kind.MIX : FilmTake.Kind.CUT, film.id(), 2, null, NOW.plusSeconds(2)));

        assertThat(taken.get(0)).isPresent();
        assertThat(taken.get(1)).isEmpty();
        store.takeRunning(taken.getFirst().orElseThrow(), UUID.randomUUID(), NOW.plusSeconds(3));
        store.settleTake(taken.getFirst().orElseThrow(), FilmTake.Settled.succeeded(
                new FilmTake.Output("media", "k/video.mp4", "video/mp4"), null, 50L), NOW.plusSeconds(4));
        assertThat(store.startTake(film.id(), FilmTake.Kind.CUT, film.id(), 2, null, NOW.plusSeconds(5))).isPresent();
    }

    @Test
    void aFilmOfTheFirstRecipeIsNotJoinedAgainWhileItsVoiceTrackIsMade() {
        Film.New film = writtenFilm();
        UUID track = madeStep(film, FilmTake.Kind.TRACK);
        madeStep(film, FilmTake.Kind.CUT);
        store.askAgain(film.id(), true, null, List.of(after(track, FilmTake.Status.SUCCEEDED, null)), NOW);

        assertThat(store.startTake(film.id(), FilmTake.Kind.CUT, film.id(), 2, null, NOW)).isEmpty();
        store.startTake(film.id(), FilmTake.Kind.TRACK, film.id(), 2, null, NOW).orElseThrow();
        assertThat(store.startTake(film.id(), FilmTake.Kind.CUT, film.id(), 2, null, NOW)).isEmpty();
    }

    @Test
    void ofARebuildAndALineChangeDecidedOnOneReadingOneIsStoredWithItsOwnTotal() throws Exception {
        Finished made = finished();
        Film.New film = made.film();
        Instant read = seen(film);

        List<Boolean> won = atOnce(2, i -> i == 0
                ? store.changeShoot(film.id(), 350, read, made.rebuild(), NOW.plusSeconds(5))
                : store.changeShot(film.id(), 70L, read,
                        List.of(after(made.line(), FilmTake.Status.SUCCEEDED, null)), NOW.plusSeconds(6)));

        assertThat(won).containsExactlyInAnyOrder(true, false);
        Film stored = store.find(film.id()).orElseThrow();
        assertThat(stored.shootAgreedCredits()).isEqualTo(won.getFirst() ? 350L : 200L);
        assertThat(stored.ceilingCredits()).isEqualTo(won.getFirst() ? 50L : 70L);
        assertThat(takes(film)).filteredOn(FilmTake::again).hasSize(won.getFirst() ? 3 : 1);
    }

    @Test
    void twoRebuildPressesDecidedOnOneReadingAskForOne() throws Exception {
        Finished made = finished();
        Film.New film = made.film();
        Instant read = seen(film);

        List<Boolean> won = atOnce(2,
                i -> store.changeShoot(film.id(), 350, read, made.rebuild(), NOW.plusSeconds(5 + i)));

        assertThat(won).containsExactlyInAnyOrder(true, false);
        assertThat(takes(film)).filteredOn(FilmTake::again).hasSize(3);
    }

    @Test
    void aDeletionTakesBackTheTotalOfARebuildAndItsWishesAndARestoreGivesNeitherBack() {
        Finished made = finished();
        Film.New film = made.film();
        assertThat(store.changeShoot(film.id(), 350, seen(film), made.rebuild(), NOW.plusSeconds(1))).isTrue();

        store.trash(film.ownerId(), film.id(), NOW.plusSeconds(2));
        assertThat(store.changeShoot(film.id(), 350, NOW.plusSeconds(2), made.rebuild(), NOW.plusSeconds(3)))
                .isFalse();
        assertThat(store.restore(film.ownerId(), film.id(), NOW.plusSeconds(4))).isTrue();

        assertThat(store.find(film.id()).orElseThrow().shootAgreedCredits()).isZero();
        assertThat(takes(film)).noneMatch(FilmTake::again);
    }

    private UUID madeClip(Film.New film, UUID scene, int number) {
        UUID take = store.startTake(film.id(), FilmTake.Kind.CLIP, scene, number, null, NOW).orElseThrow();
        store.takeRunning(take, UUID.randomUUID(), NOW);
        store.settleTake(take, FilmTake.Settled.succeeded(new FilmTake.Output("media", "k/clip.mp4", "video/mp4"),
                null, 200L), NOW);
        return take;
    }

    private boolean ask(Film.New film, UUID after) {
        return store.changeShoot(film.id(), 700, seen(film), List.of(after(after, FilmTake.Status.SUCCEEDED, null)),
                seen(film).plusSeconds(1));
    }

    private boolean choose(Film.New film, UUID take) {
        return store.choose(film.id(), take, seen(film), seen(film).plusSeconds(1));
    }

    private UUID clipInUse(Film.New film, UUID scene) {
        return FilmSituation.result(store.read(film.id()).orElseThrow(),
                new FilmSituation.Item(FilmTake.Kind.CLIP, scene)).orElseThrow().id();
    }

    @Test
    void aClipPutBackStaysInUseWhenTheOneThatWaitedIsMadeAndTheNextOneAskedForReplacesIt() {
        Film.New film = finished().film();
        UUID scene = UUID.randomUUID();
        UUID first = madeClip(film, scene, 1);
        assertThat(clipInUse(film, scene)).as("nobody chose").isEqualTo(first);
        assertThat(ask(film, first)).isTrue();
        Instant read = seen(film);

        assertThat(choose(film, first)).isTrue();

        assertThat(seen(film)).as("a press decided before decides again").isAfter(read);
        UUID second = madeClip(film, scene, 2);
        assertThat(clipInUse(film, scene)).isEqualTo(first);
        assertThat(choose(film, second)).isTrue();
        assertThat(clipInUse(film, scene)).isEqualTo(second);
        assertThat(takes(film)).filteredOn(take -> take.chosenOver() != null).hasSize(1);
        assertThat(choose(film, first)).isTrue();
        assertThat(ask(film, second)).isTrue();
        UUID third = madeClip(film, scene, 3);
        assertThat(clipInUse(film, scene)).isEqualTo(third);
    }

    @Test
    void aClipPutBackWhileAnotherServerTakesTheNextOneStaysInUseInEitherOrder() throws Exception {
        for (int round = 0; round < 5; round++) {
            Film.New film = finished().film();
            UUID scene = UUID.randomUUID();
            UUID first = madeClip(film, scene, 1);
            assertThat(ask(film, first)).isTrue();
            Instant read = seen(film);

            List<Object> both = atOnce(2, i -> i == 0
                    ? store.choose(film.id(), first, read, read.plusSeconds(1))
                    : store.startTake(film.id(), FilmTake.Kind.CLIP, scene, 2, null, read.plusSeconds(2)));

            if (Boolean.FALSE.equals(both.getFirst())) {
                assertThat(choose(film, first)).as("decided again").isTrue();
            }
            assertThat(both.getLast()).isNotEqualTo(Optional.empty());
            UUID second = takes(film).stream().filter(take -> take.tryNumber() == 2).findFirst().orElseThrow().id();
            store.takeRunning(second, UUID.randomUUID(), NOW);
            store.settleTake(second, FilmTake.Settled.succeeded(
                    new FilmTake.Output("media", "k/clip.mp4", "video/mp4"), null, 200L), NOW);
            assertThat(clipInUse(film, scene)).isEqualTo(first);
        }
    }

    @Test
    void ofAChoiceAndARebuildDecidedOnOneReadingOneIsStored() throws Exception {
        Finished made = finished();
        Film.New film = made.film();
        UUID scene = UUID.randomUUID();
        UUID first = madeClip(film, scene, 1);
        UUID second = madeClip(film, scene, 2);
        Instant read = seen(film);

        List<Boolean> won = atOnce(2, i -> i == 0
                ? store.changeShoot(film.id(), 350, read, made.rebuild(), NOW.plusSeconds(5))
                : store.choose(film.id(), first, read, NOW.plusSeconds(6)));

        assertThat(won).containsExactlyInAnyOrder(true, false);
        assertThat(clipInUse(film, scene)).isEqualTo(won.getFirst() ? second : first);
        assertThat(takes(film)).filteredOn(FilmTake::again).hasSize(won.getFirst() ? 3 : 0);
    }

    @Test
    void aChoiceChangesNothingInTheTrashNorForATakeOfAnotherFilmOrOneNotMade() {
        Film.New film = finished().film();
        UUID scene = UUID.randomUUID();
        madeClip(film, scene, 1);
        UUID second = madeClip(film, scene, 2);
        Film.New other = finished().film();
        UUID foreign = madeClip(other, UUID.randomUUID(), 1);
        UUID failed = store.startTake(film.id(), FilmTake.Kind.CLIP, scene, 3, null, NOW).orElseThrow();
        store.failStart(failed, "run_timeout", NOW);
        Instant read = seen(film);

        assertThat(store.choose(film.id(), foreign, read, NOW.plusSeconds(3))).isFalse();
        assertThat(store.choose(film.id(), failed, read, NOW.plusSeconds(3))).isFalse();
        assertThat(seen(film)).isEqualTo(read);
        store.trash(film.ownerId(), film.id(), NOW.plusSeconds(4));
        assertThat(store.choose(film.id(), second, NOW.plusSeconds(4), NOW.plusSeconds(5))).isFalse();

        assertThat(takes(film)).allMatch(take -> take.chosenOver() == null);
        assertThat(takes(other)).allMatch(take -> take.chosenOver() == null);
    }

    @Test
    void aChoiceOutlivesTheTrashAndAClipAskedForAfterADroppedWishComesIntoUse() {
        Film.New film = finished().film();
        UUID scene = UUID.randomUUID();
        UUID first = madeClip(film, scene, 1);
        UUID second = madeClip(film, scene, 2);
        assertThat(ask(film, second)).isTrue();
        // The choice counts the third clip, which waits; the deletion then drops it before it is made.
        assertThat(choose(film, first)).isTrue();
        store.trash(film.ownerId(), film.id(), NOW.plusSeconds(20));
        assertThat(store.restore(film.ownerId(), film.id(), NOW.plusSeconds(21))).isTrue();
        assertThat(clipInUse(film, scene)).isEqualTo(first);
        assertThat(takes(film)).noneMatch(FilmTake::again);

        assertThat(ask(film, second)).isTrue();
        assertThat(clipInUse(film, scene)).as("until the new one is made").isEqualTo(first);

        UUID third = madeClip(film, scene, 3);
        assertThat(clipInUse(film, scene)).as("it was asked for after the choice").isEqualTo(third);
    }

    @Test
    void twoPressesForOneSceneDecidedOnOneReadingMakeOneTry() throws Exception {
        Film.New film = finished().film();
        UUID scene = UUID.randomUUID();
        UUID first = madeClip(film, scene, 1);
        Instant read = seen(film);

        List<Boolean> won = atOnce(2, i -> store.changeShoot(film.id(), 400, read,
                List.of(after(first, FilmTake.Status.SUCCEEDED, null)), NOW.plusSeconds(5 + i)));

        assertThat(won).containsExactlyInAnyOrder(true, false);
        assertThat(takes(film)).filteredOn(FilmTake::again).hasSize(1);
    }

    private List<LineHearing> hearings(Film.New film) {
        return store.read(film.id()).orElseThrow().hearings();
    }

    @Test
    void twoServersHearASoundOnceAndNoMoreThanThreeOfAFilm() throws Exception {
        Film.New film = writtenFilm();
        List<UUID> sounds = IntStream.range(0, 5).mapToObj(i -> made(film, UUID.randomUUID())).toList();

        List<Boolean> same = atOnce(2, i -> hearings.take(film.id(), sounds.getFirst(), 3, NOW));
        assertThat(same).containsExactlyInAnyOrder(true, false);

        List<Boolean> others = atOnce(8, i -> hearings.take(film.id(), sounds.get(1 + i % 4), 3, NOW));
        assertThat(others).filteredOn(Boolean::booleanValue).hasSize(2);
        assertThat(hearings(film)).hasSize(3).allSatisfy(hearing -> assertThat(hearing.open()).isTrue());

        assertThat(hearings.failed(sounds.getFirst(), "run_failed", NOW)).isTrue();
        assertThat(hearings.take(film.id(), sounds.getFirst(), 3, NOW)).as("heard once for good").isFalse();
    }

    @Test
    void aFilmRestsWithAnOpenHearingAndIsStillSweptAndToldOfItsRunUntilThatEnds() {
        Film.New film = writtenFilm();
        UUID sound = made(film, store.read(film.id()).orElseThrow().lines().getFirst().id());
        Instant seen = seen(film);
        UUID run = UUID.randomUUID();
        Film.Content before = store.read(film.id()).orElseThrow();

        assertThat(hearings.take(film.id(), sound, 3, NOW.plusSeconds(1))).isTrue();
        assertThat(store.findAwaiting(film.ownerId(), run)).as("its run is not stored yet").containsExactly(film.id());
        assertThat(hearings.running(sound, run)).isTrue();
        assertThat(hearings.running(sound, UUID.randomUUID())).isFalse();

        assertThat(seen(film)).as("no press is decided again").isEqualTo(seen);
        store.rest(film.id(), seen);
        assertThat(jdbc.queryForObject("SELECT moving FROM film WHERE id = ?", Boolean.class, film.id())).isFalse();
        assertThat(store.findMoving(10_000, NOW)).contains(film.id());
        assertThat(store.findAwaiting(film.ownerId(), run)).containsExactly(film.id());
        assertThat(store.findAwaiting(film.ownerId(), UUID.randomUUID())).isEmpty();

        List<LineHearing.Word> words = List.of(new LineHearing.Word("Dạ", 120, 400));
        assertThat(hearings.heard(sound, words, NOW.plusSeconds(2))).isTrue();
        assertThat(hearings.failed(sound, "not_heard_in_time", NOW.plusSeconds(3))).isFalse();
        assertThat(hearings(film)).containsExactly(new LineHearing(sound, run, NOW.plusSeconds(1),
                NOW.plusSeconds(2), null, words));
        assertThat(store.read(film.id()).orElseThrow().lines()).isEqualTo(before.lines());
        assertThat(takes(film)).isEqualTo(before.takes());
        assertThat(store.findMoving(10_000, NOW)).doesNotContain(film.id());
        assertThat(store.findAwaiting(film.ownerId(), run)).isEmpty();
    }

    @Test
    void noHearingIsTakenInTheTrashAndAnOpenOneHoldsUpNoPurge() {
        Film.New film = writtenFilm();
        UUID open = made(film, UUID.randomUUID());
        UUID next = made(film, UUID.randomUUID());
        assertThat(hearings.take(film.id(), open, 3, NOW)).isTrue();
        store.rest(film.id(), seen(film));
        store.trash(film.ownerId(), film.id(), NOW.plusSeconds(1));

        assertThat(hearings.take(film.id(), next, 3, NOW.plusSeconds(2))).isFalse();
        assertThat(store.findMoving(10_000, NOW)).as("the open one is read to its end").contains(film.id());

        assertThat(store.purge(film.ownerId(), film.id())).isEqualTo(FilmStore.Purge.PURGED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM film_line_hearing WHERE film_id = ?", Long.class,
                film.id())).isZero();
    }

    @Test
    void heardWordsThatCannotBeReadDoNotKeepTheFilmFromBeingRead() {
        Film.New film = writtenFilm();
        UUID sound = made(film, UUID.randomUUID());
        hearings.take(film.id(), sound, 3, NOW);
        jdbc.update("UPDATE film_line_hearing SET ended_at = now(), heard = '{\"words\":1}'::jsonb WHERE take_id = ?",
                sound);

        assertThat(hearings(film)).singleElement().satisfies(hearing -> assertThat(hearing.heard()).isNull());
    }

    @Test
    void aStoredSettingThatCannotBeReadIsAnErrorAndNeverIgnored() {
        Film.New film = writtenFilm();
        jdbc.update("UPDATE film SET models = models || '{\"unknownSetting\":\"x\"}'::jsonb WHERE id = ?", film.id());

        assertThatThrownBy(() -> store.read(film.id())).hasStackTraceContaining("unknownSetting");
        // A film other tests sweep must be readable.
        jdbc.update("UPDATE film SET models = models - 'unknownSetting' WHERE id = ?", film.id());
    }

    private int openPictures() {
        return jdbc.queryForObject("SELECT count(*) FROM film_take WHERE item_kind IN ('character', 'place', "
                + "'picture') AND status IN ('starting', 'running') AND created_at > now() - interval '1 hour'",
                Integer.class);
    }

    @Test
    void aFilmWaitsInTheLaneItAskedForAndAsksAnewInAnother() {
        List<Film.New> films = shooting(1);
        Film.New shot = films.getFirst();
        Film.New other = film(UUID.randomUUID(), "k");
        store.insert(other);
        int pictures = openPictures();
        assertThat(store.takeTurn(shot.id(), FilmTake.Kind.PICTURE, UUID.randomUUID(), 1, null, pictures, NOW))
                .isEmpty();

        // The shot film waits for a picture, so it comes before a film that asks for one later.
        assertThat(store.takeTurn(other.id(), FilmTake.Kind.PICTURE, UUID.randomUUID(), 1, null, pictures + 1,
                NOW.plusSeconds(1))).isEmpty();
        assertThat(takeClip(shot, UUID.randomUUID(), openClips(), NOW.plusSeconds(2))).isEmpty();

        assertThat(store.find(shot.id()).orElseThrow().turnSince()).isEqualTo(NOW.plusSeconds(2));
        // It waits for a clip now and holds up no picture.
        assertThat(store.takeTurn(other.id(), FilmTake.Kind.PICTURE, UUID.randomUUID(), 1, null, pictures + 1,
                NOW.plusSeconds(3))).isPresent();
    }

    @Test
    void theFilmSweptLongestAgoComesFirstAndCanStillRest() {
        Film.New first = film(UUID.randomUUID(), "k");
        Film.New second = film(UUID.randomUUID(), "k");
        store.insert(first);
        store.insert(second);
        // Every film a test of this class left moving is swept first, so that the two below are the oldest.
        List<UUID> all = store.findMoving(10_000, NOW);
        assertThat(all).contains(first.id(), second.id());

        List<UUID> one = store.findMoving(1, NOW.plusSeconds(1));
        List<UUID> next = store.findMoving(1, NOW.plusSeconds(2));

        assertThat(next).doesNotContainAnyElementsOf(one);
        store.rest(first.id(), store.find(first.id()).orElseThrow().updatedAt());
        assertThat(store.findMoving(10_000, NOW.plusSeconds(3))).contains(second.id()).doesNotContain(first.id());
    }

    /** A shot film of a cast scene and a card, each with its picture made. */
    private record WithACard(Film.New film, Film.Scene cast, Film.Scene card, UUID castPicture, UUID cardPicture) {
    }

    private WithACard withACard() {
        WithACard made = boardWithACard();
        Film.New film = made.film();
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 200, seen(film), NOW.plusSeconds(1))).isTrue();
        return made;
    }

    /** The same film before its shoot. */
    private WithACard boardWithACard() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        Film.Cast girl = new Film.Cast(UUID.randomUUID(), 1, "girl", "Na", "look", "v1");
        Film.Place yard = new Film.Place(UUID.randomUUID(), 1, "yard", "Sân", "look");
        Film.Scene cast = new Film.Scene(UUID.randomUUID(), 1, yard.id(), 5, "night", "summary", "picture",
                "motion", List.of(girl.id()));
        Film.Scene card = new Film.Scene(UUID.randomUUID(), 2, yard.id(), 3, "night", "summary", "picture", "",
                List.of(), "Nửa đêm, nước sông dâng cao.");
        UUID claim = UUID.randomUUID();
        store.claimWriting(film.id(), claim, NOW, NOW.minusSeconds(60));
        store.saveStoryboard(film.id(), claim, new Layout("Title", null, List.of(), "{}", List.of(girl),
                List.of(yard), List.of(cast, card), List.of()), null, NOW);
        UUID castPicture = madeImage(film, FilmTake.Kind.PICTURE, cast.id());
        UUID cardPicture = madeImage(film, FilmTake.Kind.PICTURE, card.id());
        return new WithACard(film, cast, card, castPicture, cardPicture);
    }

    @Test
    void aCardIsReadBackWithItsTextAndACastSceneWithoutOne() {
        WithACard made = withACard();

        assertThat(store.read(made.film().id()).orElseThrow().scenes()).containsExactly(made.cast(), made.card());
        assertThatThrownBy(() -> jdbc.update("UPDATE film_scene SET card_text = ' ' WHERE id = ?", made.card().id()))
                .hasStackTraceContaining("card_text");
    }

    /** The words of each scene in order, {@code null} for a cast scene. */
    private List<String> words(Film.New film) {
        return store.read(film.id()).orElseThrow().scenes().stream().map(Film.Scene::cardText).toList();
    }

    @Test
    void newWordsOfACardAreStoredOnlyOnTheFilmAsReadOutsideTheTrashAndBeforeTheShoot() {
        WithACard made = boardWithACard();
        Film.New film = made.film();
        UUID card = made.card().id();
        String old = made.card().cardText();
        Instant read = seen(film);
        Instant at = NOW.plusSeconds(5);
        Film.New another = boardWithACard().film();

        assertThat(store.rewriteCard(film.id(), made.cast().id(), "Sáng hôm sau", read, at)).isFalse();
        assertThat(store.rewriteCard(another.id(), card, "Sáng hôm sau", seen(another), at)).isFalse();
        assertThat(store.rewriteCard(film.id(), card, "Sáng hôm sau", read.minusMillis(1), at)).isFalse();
        assertThat(words(film)).containsExactly(null, old);
        assertThat(seen(film)).as("a refused change touches nothing").isEqualTo(read);

        assertThat(store.rewriteCard(film.id(), card, "Sáng hôm sau", read, at)).isTrue();
        assertThat(words(film)).containsExactly(null, "Sáng hôm sau");
        assertThat(seen(film)).isEqualTo(at);
        assertThat(store.find(film.id()).orElseThrow().ceilingCredits()).isEqualTo(50L);
        assertThat(takes(film)).hasSize(2).noneMatch(FilmTake::again);
        assertThat(store.rewriteCard(film.id(), card, "Ba năm sau", read, at)).as("read before that").isFalse();

        store.trash(film.ownerId(), film.id(), NOW.plusSeconds(6));
        assertThat(store.rewriteCard(film.id(), card, "Ba năm sau", seen(film), NOW.plusSeconds(7))).isFalse();
        store.restore(film.ownerId(), film.id(), NOW.plusSeconds(8));
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 200, seen(film), NOW.plusSeconds(9))).isTrue();
        assertThat(store.rewriteCard(film.id(), card, "Ba năm sau", seen(film), NOW.plusSeconds(10))).isFalse();
        assertThat(words(film)).containsExactly(null, "Sáng hôm sau");
    }

    @Test
    void ofAShootAndNewWordsOfACardDecidedOnOneReadingOneIsStored() throws Exception {
        for (int round = 0; round < 5; round++) {
            WithACard made = boardWithACard();
            Film.New film = made.film();
            Instant read = seen(film);

            List<Boolean> stored = atOnce(2, i -> i == 0
                    ? store.markShootStarted(film.ownerId(), film.id(), 200, read, NOW.plusSeconds(5))
                    : store.rewriteCard(film.id(), made.card().id(), "Sáng hôm sau", read, NOW.plusSeconds(6)));

            assertThat(stored).containsExactlyInAnyOrder(true, false);
            assertThat(store.find(film.id()).orElseThrow().shootStartedAt() != null).isEqualTo(stored.getFirst());
            assertThat(words(film).getLast())
                    .isEqualTo(stored.getFirst() ? made.card().cardText() : "Sáng hôm sau");
        }
    }

    @Test
    void ofTwoTextsForOneCardDecidedOnOneReadingOneIsStored() throws Exception {
        WithACard made = boardWithACard();
        Film.New film = made.film();
        Instant read = seen(film);
        List<String> typed = List.of("Sáng hôm sau", "Ba năm sau");

        List<Boolean> stored = atOnce(2, i -> store.rewriteCard(film.id(), made.card().id(), typed.get(i), read,
                NOW.plusSeconds(5 + i)));

        assertThat(stored).containsExactlyInAnyOrder(true, false);
        assertThat(words(film).getLast()).isEqualTo(typed.get(stored.indexOf(true)));
    }

    @Test
    void ofARedrawnCardAndAJoinAtTheSameMomentOneIsStoredAndTheJoinWaitsForTheNewPicture() throws Exception {
        WithACard made = withACard();
        Film.New film = made.film();
        Instant read = seen(film);
        List<FilmStore.Wish> redraw = List.of(after(made.cardPicture(), FilmTake.Status.SUCCEEDED, null));

        List<Boolean> stored = atOnce(2, i -> i == 0
                ? store.changeShot(film.id(), 60L, read, redraw, NOW.plusSeconds(2))
                : store.startTake(film.id(), FilmTake.Kind.JOIN, film.id(), 1, null, NOW.plusSeconds(3)).isPresent());

        assertThat(stored).containsExactlyInAnyOrder(true, false);
        assertThat(found(film, made.cardPicture()).again()).isEqualTo(stored.getFirst());
    }

    @Test
    void theJoinIsHeldByACardBeingRedrawnAndNotByThePictureOfACastScene() {
        WithACard made = withACard();
        Film.New film = made.film();
        assertThat(store.changeShot(film.id(), 60L, seen(film),
                List.of(after(made.cardPicture(), FilmTake.Status.SUCCEEDED, null),
                        after(made.castPicture(), FilmTake.Status.SUCCEEDED, TRIED)), NOW.plusSeconds(2))).isTrue();
        assertThat(store.startTake(film.id(), FilmTake.Kind.JOIN, film.id(), 1, null, NOW.plusSeconds(3))).isEmpty();

        UUID drawing = store.startTake(film.id(), FilmTake.Kind.PICTURE, made.card().id(), 2, null,
                NOW.plusSeconds(4)).orElseThrow();
        store.takeRunning(drawing, UUID.randomUUID(), NOW.plusSeconds(5));
        assertThat(store.startTake(film.id(), FilmTake.Kind.JOIN, film.id(), 1, null, NOW.plusSeconds(6))).isEmpty();
        store.settleTake(drawing, FilmTake.Settled.succeeded(
                new FilmTake.Output("media", "k/image-1.png", "image/png"), null, 1L), NOW.plusSeconds(7));

        assertThat(found(film, made.castPicture()).again()).isTrue();
        assertThat(store.startTake(film.id(), FilmTake.Kind.JOIN, film.id(), 1, null, NOW.plusSeconds(8)))
                .isPresent();
    }
}

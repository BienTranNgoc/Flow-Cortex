package com.flowcortex.app.film;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Layout;
import com.flowcortex.film.infrastructure.FilmStore;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
        store.saveStoryboard(film.id(), claim, layout(), NOW);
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
        assertThat(store.insertCounted(first, day, 5, 2)).isEqualTo(FilmStore.ScriptStart.STARTED);
        failed(first);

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
        return new Film.New(UUID.randomUUID(), owner, key, "{\"story\":\"s\"}", new Film.Input("s", "", null, null),
                "3d", "16:9", new Film.Models("image", "clip", "720p", "voice"), 1, 50L, NOW);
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
        assertThat(store.saveStoryboard(film.id(), UUID.randomUUID(), layout, NOW)).isFalse();
        assertThat(store.saveStoryboard(film.id(), claim, layout, NOW)).isTrue();
        assertThat(store.saveStoryboard(film.id(), claim, layout, NOW)).isFalse();
        assertThat(store.failScript(film.id(), claim, "late", NOW)).isFalse();

        Film.Content content = store.content(store.find(film.id()).orElseThrow());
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
}

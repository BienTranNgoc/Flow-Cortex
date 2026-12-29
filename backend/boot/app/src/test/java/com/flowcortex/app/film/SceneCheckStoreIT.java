package com.flowcortex.app.film;

import static com.flowcortex.film.domain.SceneCheck.Finding.DRAWN_TEXT;
import static com.flowcortex.film.domain.SceneCheck.Finding.EXTRA_PEOPLE;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.domain.SceneCheck.Judgement;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.film.infrastructure.SceneCheckStore.Asked;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The checks of clips in the database: one winner for every step, whoever presses, stops or deletes meanwhile. */
@Testcontainers
@SpringBootTest
class SceneCheckStoreIT extends AbstractPostgresBootTest {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);
    private static final Judgement PEOPLE = new Judgement(List.of(EXTRA_PEOPLE), null, "model", 3000, 90);

    @Autowired
    private FilmStore films;

    @Autowired
    private SceneCheckStore store;

    @Autowired
    private JdbcTemplate jdbc;

    // A cached context of another class may run a live job runner over the shared database.
    @BeforeEach
    void holdTheSweeps() {
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() + interval '1 day', lease_token = NULL, "
                + "lease_owner = NULL, lease_until = NULL WHERE name IN ('film.drive', 'film.check')");
        // Judgements count against a limit across all films.
        jdbc.update("DELETE FROM film_scene_check WHERE ended_at IS NULL");
    }

    @AfterEach
    void releaseTheSweeps() {
        jdbc.update("DELETE FROM film_scene_check WHERE ended_at IS NULL");
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() WHERE name IN ('film.drive', 'film.check')");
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

    private record Shot(Film film, List<UUID> clips) {
    }

    /** A film with this many made clips. */
    private Shot shot(int clips) {
        return shot(UUID.randomUUID(), clips);
    }

    private Shot shot(UUID owner, int clips) {
        Film.New film = new Film.New(UUID.randomUUID(), owner, UUID.randomUUID().toString(), "{\"story\":\"s\"}",
                new Film.Input("s", "", null, null), "3d", "16:9", new Film.Models("image", "clip", "720p", "voice"),
                1, 50L, NOW);
        films.insert(film);
        List<UUID> made = IntStream.range(0, clips).mapToObj(i -> {
            UUID take = films.startTake(film.id(), FilmTake.Kind.CLIP, UUID.randomUUID(), 1, null, NOW).orElseThrow();
            films.takeRunning(take, UUID.randomUUID(), NOW);
            films.settleTake(take, FilmTake.Settled.succeeded(
                    new FilmTake.Output("media", "k/clip.mp4", "video/mp4"), null, 200L), NOW);
            return take;
        }).toList();
        return new Shot(films.find(film.id()).orElseThrow(), made);
    }

    private Asked ask(Shot shot, Instant now) {
        return store.ask(shot.film(), shot.clips(), DAY, 100, now);
    }

    private List<SceneCheck> checks(Shot shot) {
        return films.read(shot.film().id()).orElseThrow().checks();
    }

    /** The check of the film's one clip. */
    private SceneCheck check(Shot shot) {
        List<SceneCheck> checks = checks(shot);
        assertThat(checks).hasSize(1);
        return checks.getFirst();
    }

    private boolean judged(Shot shot, SceneCheck check, UUID claim, Judgement judgement, Instant now) {
        return store.judged(shot.film().ownerId(), check, claim, judgement, 1, new BigDecimal("0.25"), DAY, now);
    }

    private long used(UUID owner, String column) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(" + column + "), 0) FROM film_check_usage "
                + "WHERE owner_id = ?", Long.class, owner);
    }

    @Test
    void twoPressesAtTheSameMomentAskForEveryClipOnce() throws Exception {
        Shot shot = shot(3);

        List<Asked> pressed = atOnce(2, i -> ask(shot, NOW));

        assertThat(pressed).containsExactlyInAnyOrder(Asked.ASKED, Asked.NOTHING);
        assertThat(checks(shot)).hasSize(3).allSatisfy(check -> assertThat(check)
                .isEqualTo(new SceneCheck(check.takeId(), NOW, 1, null, null, 0, null, null)));
        assertThat(used(shot.film().ownerId(), "checks")).isEqualTo(3);
        assertThat(store.findOpen(1000)).containsOnlyOnce(shot.film().id());
    }

    @Test
    void aPressAboveTheDaysLimitAsksForNothingAndTheNextDayOpens() throws Exception {
        UUID owner = UUID.randomUUID();
        List<Shot> shots = List.of(shot(owner, 3), shot(owner, 3));

        assertThat(store.ask(shots.getFirst().film(), shots.getFirst().clips(), DAY, 2, NOW))
                .isEqualTo(Asked.DAY_FULL);
        assertThat(checks(shots.getFirst())).isEmpty();
        List<Asked> pressed = atOnce(2,
                i -> store.ask(shots.get(i).film(), shots.get(i).clips(), DAY, 5, NOW));

        assertThat(pressed).containsExactlyInAnyOrder(Asked.ASKED, Asked.DAY_FULL);
        assertThat(used(owner, "checks")).isEqualTo(3);
        Shot refused = shots.get(pressed.indexOf(Asked.DAY_FULL));
        assertThat(checks(refused)).isEmpty();
        assertThat(store.ask(refused.film(), refused.clips(), DAY.plusDays(1), 5, NOW)).isEqualTo(Asked.ASKED);
    }

    @Test
    void ofTwoServersOneMayAskTheModelAndASilentOneIsTakenOverOnce() throws Exception {
        Shot shot = shot(1);
        ask(shot, NOW);
        SceneCheck check = check(shot);
        UUID run = UUID.randomUUID();
        assertThat(store.running(check, run)).isTrue();
        assertThat(store.running(check, UUID.randomUUID())).isFalse();
        assertThat(check(shot).runId()).isEqualTo(run);

        List<Boolean> first = atOnce(2, i -> store.claim(check, UUID.randomUUID(), 4, NOW));
        assertThat(first).containsExactlyInAnyOrder(true, false);
        assertThat(store.claim(check, UUID.randomUUID(), 4, NOW.plusSeconds(180))).isFalse();
        assertThat(store.end(check, "judge_lost", NOW.plusSeconds(180))).as("it may still answer").isFalse();

        List<Boolean> second = atOnce(2, i -> store.claim(check, UUID.randomUUID(), 4, NOW.plusSeconds(181)));
        assertThat(second).containsExactlyInAnyOrder(true, false);
        assertThat(store.claim(check, UUID.randomUUID(), 4, NOW.plusSeconds(400))).as("never a third time").isFalse();
        assertThat(check(shot).lost(NOW.plusSeconds(400))).isTrue();
        assertThat(store.end(check, "judge_lost", NOW.plusSeconds(400))).isTrue();
        assertThat(check(shot).state(NOW)).isEqualTo(SceneCheck.State.UNKNOWN);
    }

    @Test
    void noJudgementBeginsTooLateToEndInTime() {
        Shot shot = shot(1);
        ask(shot, NOW);
        Instant last = NOW.plus(Duration.ofMinutes(7));

        assertThat(store.claim(check(shot), UUID.randomUUID(), 4, last.plusSeconds(1))).isFalse();
        assertThat(store.claim(check(shot), UUID.randomUUID(), 4, last)).isTrue();
    }

    @Test
    void theModelIsAskedAboutFourClipsOfAllFilmsAtOnce() throws Exception {
        List<Shot> shots = List.of(shot(3), shot(3));
        shots.forEach(shot -> ask(shot, NOW));
        List<SceneCheck> open = shots.stream().flatMap(shot -> checks(shot).stream()).toList();
        List<UUID> claims = IntStream.range(0, 6).mapToObj(i -> UUID.randomUUID()).toList();

        List<Boolean> claimed = atOnce(6, i -> store.claim(open.get(i), claims.get(i), 4, NOW));

        assertThat(claimed).filteredOn(Boolean::booleanValue).hasSize(4);
        int won = claimed.indexOf(true);
        int lost = claimed.indexOf(false);
        assertThat(judged(shots.get(won / 3), open.get(won), claims.get(won), PEOPLE, NOW)).isTrue();
        assertThat(store.claim(open.get(lost), claims.get(lost), 4, NOW)).as("a place is free").isTrue();
    }

    @Test
    void aResultIsStoredOnceByTheServerThatHoldsTheClaimAndLeavesFilmAndTriesAsTheyWere() {
        Shot shot = shot(1);
        UUID film = shot.film().id();
        String before = jdbc.queryForObject("SELECT film::text FROM film WHERE id = ?", String.class, film);
        String take = jdbc.queryForObject("SELECT t::text FROM film_take t WHERE film_id = ?", String.class, film);
        ask(shot, NOW);
        SceneCheck check = check(shot);
        store.running(check, UUID.randomUUID());
        UUID claim = UUID.randomUUID();
        store.claim(check, claim, 4, NOW);

        assertThat(judged(shot, check, UUID.randomUUID(), Judgement.unknown("judge_timeout"), NOW)).isFalse();
        assertThat(judged(shot, check, claim, new Judgement(List.of(EXTRA_PEOPLE, DRAWN_TEXT), null, "model", 3000,
                90), NOW.plusSeconds(5))).isTrue();
        assertThat(judged(shot, check, claim, new Judgement(List.of(), null, "model", 1, 1), NOW.plusSeconds(6)))
                .isFalse();

        assertThat(check(shot).findings()).containsExactly(EXTRA_PEOPLE, DRAWN_TEXT);
        assertThat(check(shot).endedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(jdbc.queryForMap("SELECT rules, model, unknown_code FROM film_scene_check WHERE film_id = ?", film))
                .containsEntry("rules", 1).containsEntry("model", "model").containsEntry("unknown_code", null);
        assertThat(ask(shot, NOW.plus(Duration.ofDays(1)))).as("judged for good").isEqualTo(Asked.NOTHING);
        assertThat(used(shot.film().ownerId(), "input_tokens")).as("every answer is paid").isEqualTo(3001);
        assertThat(used(shot.film().ownerId(), "output_tokens")).isEqualTo(91);
        assertThat(jdbc.queryForObject("SELECT film::text FROM film WHERE id = ?", String.class, film))
                .isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT t::text FROM film_take t WHERE film_id = ?", String.class, film))
                .isEqualTo(take);
    }

    @Test
    void aClipThatCouldNotBeJudgedCanBeAskedForThreeTimesAndAnOldAnswerIsNotItsResult() {
        Shot shot = shot(1);
        ask(shot, NOW);
        SceneCheck first = check(shot);
        store.running(first, UUID.randomUUID());
        assertThat(store.end(first, "run_failed", NOW.plusSeconds(1))).isTrue();

        assertThat(ask(shot, NOW.plusSeconds(2))).isEqualTo(Asked.ASKED);
        SceneCheck second = check(shot);
        assertThat(second).isEqualTo(new SceneCheck(first.takeId(), NOW.plusSeconds(2), 2, null, null, 0, null, null));
        assertThat(store.end(first, "run_failed", NOW.plusSeconds(3))).as("of the ask before").isFalse();
        assertThat(store.running(first, UUID.randomUUID())).isFalse();
        assertThat(store.claim(first, UUID.randomUUID(), 4, NOW.plusSeconds(3))).isFalse();

        Instant late = NOW.plus(Duration.ofMinutes(11));
        assertThat(ask(shot, NOW.plusSeconds(4))).as("still being checked").isEqualTo(Asked.NOTHING);
        assertThat(ask(shot, late)).as("out of time").isEqualTo(Asked.ASKED);
        store.end(check(shot), "run_failed", late);
        assertThat(ask(shot, late.plusSeconds(1))).isEqualTo(Asked.NOTHING);
        assertThat(used(shot.film().ownerId(), "checks")).isEqualTo(3);
    }

    @Test
    void whatNobodyEndedInTimeIsGivenUp() {
        Shot late = shot(1);
        Shot fresh = shot(1);
        ask(late, NOW);
        ask(fresh, NOW.plusSeconds(60));

        store.giveUp(NOW.plus(Duration.ofMinutes(10)).plusSeconds(1));

        assertThat(check(late).open()).isFalse();
        assertThat(check(late).findings()).isNull();
        assertThat(jdbc.queryForObject("SELECT unknown_code FROM film_scene_check WHERE film_id = ?", String.class,
                late.film().id())).isEqualTo("check_timeout");
        assertThat(check(fresh).open()).isTrue();
    }

    @Test
    void aDeletedFilmIsNotAskedForLosesItsOpenChecksAndKeepsTheResultsItHas() {
        Shot shot = shot(2);
        UUID owner = shot.film().ownerId();
        UUID film = shot.film().id();
        ask(shot, NOW);
        List<SceneCheck> open = checks(shot);
        UUID claim = UUID.randomUUID();
        store.claim(open.get(0), claim, 4, NOW);
        judged(shot, open.get(0), claim, PEOPLE, NOW);
        UUID second = UUID.randomUUID();
        store.claim(open.get(1), second, 4, NOW);
        store.running(open.get(1), UUID.randomUUID());

        films.trash(owner, film, NOW.plusSeconds(1));

        assertThat(checks(shot)).extracting(SceneCheck::takeId).containsExactly(open.get(0).takeId());
        assertThat(judged(shot, open.get(1), second, PEOPLE, NOW.plusSeconds(2))).isFalse();
        assertThat(used(owner, "input_tokens")).as("paid all the same").isEqualTo(6000);
        assertThat(ask(shot, NOW.plusSeconds(3))).isEqualTo(Asked.NOTHING);

        assertThat(films.restore(owner, film, NOW.plusSeconds(4))).isTrue();
        assertThat(ask(shot, NOW.plusSeconds(5))).isEqualTo(Asked.ASKED);
        assertThat(checks(shot)).filteredOn(SceneCheck::open).singleElement()
                .satisfies(check -> assertThat(check.asks()).isEqualTo(1));

        films.trash(owner, film, NOW.plusSeconds(6));
        assertThat(films.purge(owner, film)).isEqualTo(FilmStore.Purge.PURGED);
        assertThat(used(owner, "input_tokens")).isEqualTo(6000);
        assertThat(used(owner, "checks")).isEqualTo(3);
    }

    @Test
    void ofAPressAndADeletionAtTheSameMomentNoOpenCheckIsLeft() throws Exception {
        for (int round = 0; round < 5; round++) {
            Shot shot = shot(3);

            atOnce(2, i -> i == 0 ? ask(shot, NOW)
                    : films.trash(shot.film().ownerId(), shot.film().id(), NOW.plusSeconds(1)));

            assertThat(checks(shot)).isEmpty();
        }
    }

    @Test
    void theChecksOfAFilmWaitingForARunAreFoundByItsOwnerOnly() {
        Shot shot = shot(1);
        UUID owner = shot.film().ownerId();
        UUID run = UUID.randomUUID();
        ask(shot, NOW);
        assertThat(store.findAwaiting(owner, run)).as("its run is not stored yet").containsExactly(shot.film().id());

        store.running(check(shot), run);
        assertThat(store.findAwaiting(owner, run)).containsExactly(shot.film().id());
        assertThat(store.findAwaiting(owner, UUID.randomUUID())).isEmpty();
        assertThat(store.findAwaiting(UUID.randomUUID(), run)).isEmpty();

        store.end(check(shot), "run_failed", NOW);
        assertThat(store.findAwaiting(owner, run)).isEmpty();
        assertThat(store.findOpen(1000)).doesNotContain(shot.film().id());
    }

    @Test
    void findingsThatCannotBeReadAreNeitherClearNorAskedForAgain() {
        Shot shot = shot(1);
        ask(shot, NOW);
        SceneCheck check = check(shot);
        UUID claim = UUID.randomUUID();
        store.claim(check, claim, 4, NOW);
        judged(shot, check, claim, PEOPLE, NOW);

        for (String damaged : List.of("[\"A_LATER_FINDING\"]", "{}", "[null]")) {
            jdbc.update("UPDATE film_scene_check SET findings = CAST(? AS jsonb) WHERE film_id = ?", damaged,
                    shot.film().id());

            assertThat(check(shot).state(NOW)).as(damaged).isEqualTo(SceneCheck.State.UNKNOWN);
            assertThat(check(shot).asks()).isEqualTo(SceneCheck.MOST_ASKS);
        }
    }
}

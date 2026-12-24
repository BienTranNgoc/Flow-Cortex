package com.flowcortex.app.film;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Layout;
import com.flowcortex.film.infrastructure.FilmStore;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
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

    // A cached context of another class may run a live job runner over the shared database.
    @BeforeEach
    void holdTheSweep() {
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() + interval '1 day', lease_token = NULL, "
                + "lease_owner = NULL, lease_until = NULL WHERE name = 'film.drive'");
    }

    @AfterEach
    void releaseTheSweep() {
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() WHERE name = 'film.drive'");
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
        assertThat(store.markShootStarted(UUID.randomUUID(), film.id(), 9, NOW)).isFalse();
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 9, NOW)).isTrue();
        assertThat(store.markShootStarted(film.ownerId(), film.id(), 9, NOW)).isFalse();
    }

    @Test
    void anItemHasOneOpenTryAndEachTryNumberOnce() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID item = UUID.randomUUID();
        FilmTake.Kind clip = FilmTake.Kind.CLIP;

        UUID take = store.startTake(film.id(), clip, item, 1, NOW).orElseThrow();
        assertThat(store.startTake(film.id(), clip, item, 1, NOW)).isEmpty();
        assertThat(store.startTake(film.id(), clip, item, 2, NOW)).isEmpty();
        assertThat(store.takeRunning(take, UUID.randomUUID(), NOW)).isTrue();
        assertThat(store.takeRunning(take, UUID.randomUUID(), NOW)).isFalse();
        assertThat(store.failStart(take, "late", NOW)).as("a try with a run is settled from it").isFalse();
        FilmTake.Settled failed = FilmTake.Settled.failed("provider_error", "message", 0L);
        assertThat(store.settleTake(take, failed, NOW)).isTrue();
        assertThat(store.settleTake(take, failed, NOW)).isFalse();
        assertThat(store.startTake(film.id(), clip, item, 1, NOW)).isEmpty();
        assertThat(store.startTake(film.id(), clip, item, 2, NOW)).isPresent();
        assertThat(store.content(store.find(film.id()).orElseThrow()).takes()).hasSize(2);
    }

    @Test
    void aRunStartedForATryAlreadyGivenUpIsStillRecordedAndSettled() {
        Film.New film = film(UUID.randomUUID(), "k");
        store.insert(film);
        UUID item = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        UUID take = store.startTake(film.id(), FilmTake.Kind.LINE, item, 1, NOW).orElseThrow();
        assertThat(store.failStart(take, "insufficient_credits", NOW)).isTrue();

        assertThat(store.takeRunning(take, run, NOW)).isTrue();
        assertThat(store.content(store.find(film.id()).orElseThrow()).takes()).singleElement()
                .satisfies(found -> assertThat(found.status()).isEqualTo(FilmTake.Status.RUNNING));

        // With a newer try open the old one cannot be reopened, but its run is still settled.
        UUID second = store.startTake(film.id(), FilmTake.Kind.PICTURE, item, 1, NOW).orElseThrow();
        store.failStart(second, "start_lost", NOW);
        store.startTake(film.id(), FilmTake.Kind.PICTURE, item, 2, NOW).orElseThrow();
        assertThat(store.takeRunning(second, run, NOW)).isTrue();
        assertThat(store.settleTake(second, FilmTake.Settled.failed("run_failed", null, 5L), NOW)).isTrue();
        assertThat(store.settleTake(second, FilmTake.Settled.failed("run_failed", null, 5L), NOW)).isFalse();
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

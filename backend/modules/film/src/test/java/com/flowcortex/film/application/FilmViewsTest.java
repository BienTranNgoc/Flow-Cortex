package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.LineCheck;
import com.flowcortex.film.domain.LineTrack;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.domain.SceneTakes;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class FilmViewsTest {

    private final Films film = new Films();
    private final AssetFiles files = mock(AssetFiles.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p",
            "voice", List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "a man", "male")), 3, 4, 2, 2, 20,
            true, 100);
    private final FilmMusic music = FilmMusicTest.set(FilmMusicTest.entry("sad-a", "sad"));
    private final MediaJobs media = mock(MediaJobs.class);
    private final FilmViews views = new FilmViews(files, prices, runs, properties, music, media, "media",
            Clock.fixed(Films.NOW, ZoneOffset.UTC));

    @Test
    void theViewNamesTheMoodOfTheFilmsTrackAndNoneForATrackThatLeftTheSet() {
        signs();
        assertThat(views.of(film.content()).music()).isNull();
        film.musicTrack = "sad-a";
        assertThat(views.of(film.content()).music()).isEqualTo("sad");
        film.musicTrack = "left-the-set";
        assertThat(views.of(film.content()).music()).isNull();
    }

    @Test
    void theViewNamesTheOwnersMusicAndNoneOnceItIsGone() {
        signs();
        film.ownMusic = UUID.randomUUID();
        assertThat(views.of(film.content()).music()).isEqualTo("own");
        film.ownMusicGone = true;
        film.musicTrack = "sad-a";
        assertThat(views.of(film.content()).music()).isNull();
    }

    @Test
    void theFilmsTrackComesWithItsLinkForTheDayAndNoneWithoutMusicOrForATrackThatLeftTheSet() {
        signs();
        assertThat(views.of(film.content()).musicUrl()).isNull();
        film.musicTrack = "left-the-set";
        assertThat(views.of(film.content()).musicUrl()).isNull();

        film.musicTrack = "sad-a";
        assertThat(views.of(film.content()).musicUrl()).isEqualTo("INLINE/music");
        verify(files).signForDay(eq("media"), eq("content/film-music/sad-a.mp3"), eq(AssetFiles.Disposition.INLINE),
                anyString(), any());
    }

    @Test
    void theOwnersMusicComesWithItsLinkOnceKeptAndUntilItIsGone() {
        signs();
        film.ownMusic = UUID.randomUUID();
        assertThat(views.of(film.content()).musicUrl()).as("not kept yet").isNull();

        when(media.filmPicture(film.owner, film.ownMusic)).thenReturn(Optional.of(new MediaAssetInput(film.ownMusic,
                new MediaJobInput("media", "media", "content/film/copy"))));
        assertThat(views.of(film.content()).musicUrl()).isEqualTo("INLINE/music");
        verify(files).signForDay(eq("media"), eq("content/film/copy"), eq(AssetFiles.Disposition.INLINE),
                anyString(), any());

        film.ownMusicGone = true;
        film.musicTrack = "sad-a";
        assertThat(views.of(film.content()).musicUrl()).isNull();
    }

    @Test
    void musicThatCannotBeLookedUpOrSignedLeavesTheRestOfTheFilmReadable() {
        signs();
        film.storyboard();
        film.ownMusic = UUID.randomUUID();
        when(media.filmPicture(film.owner, film.ownMusic)).thenThrow(new IllegalStateException("unreachable"));
        assertReadableWithoutAMusicLink();

        film.ownMusic = null;
        film.musicTrack = "sad-a";
        doThrow(new IllegalStateException("no keys")).when(files)
                .signForDay(anyString(), eq("content/film-music/sad-a.mp3"), any(), anyString(), any());
        assertReadableWithoutAMusicLink();
    }

    private void assertReadableWithoutAMusicLink() {
        FilmView view = views.of(film.content());
        assertThat(view.musicUrl()).isNull();
        assertThat(view.music()).isNotNull();
        assertThat(view.scenes().getFirst().picture().url()).isEqualTo("INLINE/scene-1.png");
    }

    @Test
    void aMadePictureWhoseLaterTryFailedStaysDoneSaysWhyAndCanBeDrawnAgain() {
        signs();
        film.storyboard();
        film.failed(FilmTake.Kind.PICTURE, film.first.id(), 2, "image_refused", true, false);
        when(prices.one(any(), any(), anyBoolean())).thenReturn(9L);

        FilmView view = views.of(film.content());

        FilmView.Item picture = view.scenes().getFirst().picture();
        assertThat(picture.state()).isEqualTo(FilmSituation.ItemState.DONE);
        assertThat(picture.url()).isEqualTo("INLINE/scene-1.png");
        assertThat(picture.failureCode()).isEqualTo("image_refused");
        assertThat(picture.tries()).isEqualTo(2);
        assertThat(picture.retryCredits()).isEqualTo(9L);
        assertThat(view.scenes().getFirst().lines().getFirst().sound().retryCredits()).isEqualTo(9L);
        assertThat(view.characters().getFirst().picture().retryCredits()).isEqualTo(9L);
        assertThat(view.failureCode()).isNull();
        assertThat(view.voices()).containsExactly(new FilmView.Voice("v1", "female"),
                new FilmView.Voice("v2", "male"));
    }

    private List<LineCheck.State> checks() {
        return views.of(film.content()).scenes().stream()
                .flatMap(scene -> scene.lines().stream())
                .map(FilmView.Line::check)
                .toList();
    }

    @Test
    void eachLineTellsWhatWasHeardInItsSoundAndNothingElseOfTheFilmChanges() {
        signs();
        film.storyboard();
        FilmView before = views.of(film.content());
        film.heardAs(film.line, "");
        film.heardAs(film.told, "trời tối");

        FilmView view = views.of(film.content());

        assertThat(checks()).containsExactly(LineCheck.State.UNKNOWN, LineCheck.State.GOOD);
        assertThat(view.status()).isEqualTo(before.status());
        assertThat(view.offers()).isEqualTo(before.offers());
        assertThat(view.progress()).isEqualTo(before.progress());
        assertThat(view.spentCredits()).isEqualTo(before.spentCredits());

        film.wished(FilmTake.Kind.LINE, film.told.id());
        assertThat(checks()).containsExactly(LineCheck.State.UNKNOWN, null);
    }

    @Test
    void theLinesOfAFilmFinishedBeforeTheyWereHeardTellNothing() {
        signs();
        film.finished();

        assertThat(checks()).containsExactly(null, null);
    }

    @Test
    void aFailedClipBesideARunningOneSaysWhyOnItsSceneOnlyAndOffersItsOwnReshoot() {
        signs();
        film.storyboard();
        film.shootAgreed = 1000L;
        film.failed(FilmTake.Kind.CLIP, film.first.id(), 1, "lease_expired", true, false);
        FilmTake running = film.take(FilmTake.Kind.CLIP, film.second.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        Instant heard = Films.NOW.minusSeconds(20);
        when(runs.lastHeard(film.owner, List.of(running.runId()))).thenReturn(Map.of(running.runId(), heard));

        FilmView view = views.of(film.content());

        assertThat(view.failureCode()).isNull();
        FilmView.Item failed = view.scenes().getFirst().clip();
        assertThat(failed.failureCode()).isEqualTo("lease_expired");
        assertThat(failed.retryCredits()).isEqualTo(200L);
        assertThat(failed.heardAt()).isEqualTo(Films.NOW);
        assertThat(failed.state()).isEqualTo(FilmSituation.ItemState.FAILED);
        assertThat(failed.url()).isNull();
        assertThat(view.scenes().getFirst().picture().state()).isEqualTo(FilmSituation.ItemState.DONE);
        assertThat(view.scenes().getFirst().picture().url()).isEqualTo("INLINE/scene-1.png");
        assertThat(view.scenes().getLast().clip().heardAt()).isEqualTo(heard);
        assertThat(view.scenes().getLast().clip().retryCredits()).isNull();
        assertThat(view.waitingForTurn()).isFalse();
    }

    @Test
    void aFilmWaitsForItsTurnWhileNothingOfItIsUnderWay() {
        signs();
        film.storyboard();
        film.shootAgreed = 1000L;
        film.turnSince = Films.NOW;

        assertThat(views.of(film.content()).waitingForTurn()).isTrue();

        film.take(FilmTake.Kind.CLIP, film.first.id(), 1, FilmTake.Status.RUNNING, null, null);
        assertThat(views.of(film.content()).waitingForTurn()).isFalse();
    }

    private void signs() {
        when(files.serves("media")).thenReturn(true);
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> new AssetFileLink(call.getArgument(2) + "/" + call.getArgument(3),
                        Films.NOW.plus(Duration.ofMinutes(15))));
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(0L, 0L));
    }

    @Test
    void aShootAboveItsAgreementSaysThatThePriceChangedOnceThatPriceIsKnown() {
        signs();
        film.storyboard();
        film.shootAgreed = 10L;
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(12L, 3L));

        assertThat(views.of(film.content()).failureCode()).isEqualTo("price_changed");

        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(null, null));
        assertThat(views.of(film.content()).failureCode()).isNull();

        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(7L, 3L));
        assertThat(views.of(film.content()).failureCode()).isNull();
    }

    @Test
    void theShootPriceShowsItsTwoPartsAndTheFilmItsCeilingAndTheLengthOfEachLine() {
        signs();
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(12L, 3L));
        film.ceiling = 50L;
        film.done(FilmTake.Kind.LINE, film.line.id());

        FilmView view = views.of(film.content());

        assertThat(view.shootCredits()).isEqualTo(15);
        assertThat(view.shootClipCredits()).isEqualTo(12);
        assertThat(view.shootFinishCredits()).isEqualTo(3);
        assertThat(view.ceilingCredits()).isEqualTo(50);
        assertThat(view.scenes()).flatExtracting(FilmView.Scene::lines)
                .extracting(FilmView.Line::id, FilmView.Line::durationMs)
                .contains(tuple(film.line.id(), 1500), tuple(film.told.id(), null));
    }

    @Test
    void aFailedItemShowsItsCodeAndTheFilmWhatItSpent() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(9L);
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.take(FilmTake.Kind.PLACE, film.yard.id(), 2, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.LINE, film.line.id());
        film.done(FilmTake.Kind.LINE, film.told.id());

        FilmView view = views.of(film.content());

        assertThat(view.status()).isEqualTo(FilmSituation.Status.STORYBOARD);
        assertThat(view.failureCode()).isEqualTo("run_timeout");
        assertThat(view.characters().getFirst().picture().state()).isEqualTo(FilmSituation.ItemState.DONE);
        assertThat(view.characters().getFirst().picture().url()).isEqualTo("INLINE/Na.png");
        assertThat(view.places().getFirst().picture().failureCode()).isEqualTo("run_timeout");
        assertThat(view.scenes().getFirst().picture().state()).isEqualTo(FilmSituation.ItemState.PENDING);
        assertThat(view.places().getFirst().picture().retryCredits()).isEqualTo(9L);
        assertThat(view.scenes().getFirst().picture().retryCredits()).as("never made").isNull();
        assertThat(view.seconds()).isEqualTo(11);
        assertThat(view.spentCredits()).isEqualTo(30);
        assertThat(view.offers()).containsExactly(new FilmView.Offer(FilmSituation.Action.RESUME, 0L));
        assertThat(view.film()).isNull();
    }

    @Test
    void aFilmBeingWrittenIsDraftingWithoutScenesAndOneWhoseScriptFailedTellsWhy() {
        signs();
        film.scriptState = Film.ScriptState.WRITING;
        FilmView writing = views.of(new Film.Content(film.content().film(), List.of(), List.of(), List.of(),
                List.of(), List.of()));
        assertThat(writing.status()).isEqualTo(FilmSituation.Status.DRAFTING);
        assertThat(writing.scenes()).isEmpty();
        assertThat(writing.characters()).isEmpty();
        assertThat(writing.progress()).isEqualTo(new FilmView.Progress(0, 0, 0, 0));
        assertThat(writing.shootCredits()).isNull();
        assertThat(writing.offers()).isEmpty();

        film.scriptState = Film.ScriptState.FAILED;
        FilmView failed = views.of(new Film.Content(film.content().film(), List.of(), List.of(), List.of(),
                List.of(), List.of()));
        assertThat(failed.status()).isEqualTo(FilmSituation.Status.FAILED);
        assertThat(failed.failureCode()).isEqualTo("writer_busy");
        assertThat(failed.offers()).containsExactly(new FilmView.Offer(FilmSituation.Action.RESUME, 0L));
    }

    private void assertDrafting(int made) {
        FilmView view = views.of(film.content());
        assertThat(view.status()).isEqualTo(FilmSituation.Status.DRAFTING);
        assertThat(view.progress()).isEqualTo(new FilmView.Progress(made, 6, 0, 2));
        assertThat(view.scenes()).extracting(FilmView.Scene::position, FilmView.Scene::summary)
                .containsExactly(tuple(1, "summary"), tuple(2, "summary"));
        assertThat(view.failureCode()).isNull();
        assertThat(view.offers()).isEmpty();
    }

    @Test
    void aStoryboardIsDraftingWithItsCountsFromBeforeItsFirstItemUntilAnItemFailedTwice() {
        signs();
        assertDrafting(0);

        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.done(FilmTake.Kind.LINE, film.line.id());
        film.done(FilmTake.Kind.LINE, film.told.id());
        FilmTake running = film.take(FilmTake.Kind.PLACE, film.yard.id(), 1, FilmTake.Status.RUNNING, null, null);
        assertDrafting(3);

        film.takes.remove(running);
        film.failed(FilmTake.Kind.PLACE, film.yard.id(), 1, "run_timeout", true, false);
        assertDrafting(3);

        film.failed(FilmTake.Kind.PLACE, film.yard.id(), 2, "run_timeout", true, false);
        assertThat(views.of(film.content()).status()).isEqualTo(FilmSituation.Status.STORYBOARD);
    }

    @Test
    void aPictureAndAVoiceThatFailedTwiceKeepTheirPlaceWithTheirRedoAndTheOthersStay() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(9L);
        film.storyboard();
        film.takes.removeIf(take -> take.itemId().equals(film.first.id()) || take.itemId().equals(film.line.id()));
        film.failed(FilmTake.Kind.PICTURE, film.first.id(), 2, "image_refused", true, false);
        film.failed(FilmTake.Kind.LINE, film.line.id(), 2, "run_timeout", true, false);

        FilmView view = views.of(film.content());

        FilmView.Scene scene = view.scenes().getFirst();
        assertThat(scene.picture()).isEqualTo(new FilmView.Item(FilmSituation.ItemState.FAILED, null,
                "image_refused", 9L, null, 2, null, false, null));
        assertThat(scene.lines()).singleElement().satisfies(line -> {
            assertThat(line.words()).isEqualTo("Dạ.");
            assertThat(line.sound()).isEqualTo(new FilmView.Item(FilmSituation.ItemState.FAILED, null,
                    "run_timeout", 9L, null, 2, null, false, null));
            assertThat(line.durationMs()).isNull();
        });
        FilmView.Scene other = view.scenes().getLast();
        assertThat(other.picture().url()).isEqualTo("INLINE/scene-2.png");
        assertThat(other.lines().getFirst().sound().url()).isEqualTo("INLINE/line-2.wav");
        assertThat(other.lines().getFirst().durationMs()).isEqualTo(1500);
        assertThat(view.progress()).isEqualTo(new FilmView.Progress(4, 6, 0, 2));
    }

    @Test
    void oneLineWithoutSoundIsCountedAndHoldsTheShoot() {
        signs();
        film.storyboard();
        film.takes.removeIf(take -> take.itemId().equals(film.told.id()));
        film.failed(FilmTake.Kind.LINE, film.told.id(), 2, "run_timeout", true, false);

        FilmView view = views.of(film.content());

        assertThat(view.status()).isEqualTo(FilmSituation.Status.STORYBOARD);
        assertThat(view.offers()).containsExactly(new FilmView.Offer(FilmSituation.Action.RESUME, 0L));
        assertThat(view.progress()).isEqualTo(new FilmView.Progress(5, 6, 0, 2));
    }

    @Test
    void aPictureBeingDrawnAgainHoldsTheShootUntilItWentQuietAndItsRedoIsOfferedAgain() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(9L);
        film.storyboard();
        FilmTake running = film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(firstScene().picture().state()).isEqualTo(FilmSituation.ItemState.RUNNING);
        assertThat(firstScene().picture().retryCredits()).isNull();
        assertThat(views.of(film.content()).offers()).isEmpty();

        film.takes.remove(running);
        film.failed(FilmTake.Kind.PICTURE, film.first.id(), 2, "lease_expired", true, false);

        assertThat(firstScene().picture().failureCode()).isEqualTo("lease_expired");
        assertThat(firstScene().picture().retryCredits()).isEqualTo(9L);
        assertThat(views.of(film.content()).offers())
                .containsExactly(new FilmView.Offer(FilmSituation.Action.SHOOT, 0L));
    }

    /** The address of a file is its key, so that two files of one name differ. */
    private void signsByKey() {
        signs();
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> new AssetFileLink(call.getArgument(1), Films.NOW.plus(Duration.ofMinutes(15))));
    }

    @Test
    void theNewestSoundOfALineGivesItsFileItsLengthItsWordsAndItsVoice() {
        signsByKey();
        film.storyboard();
        FilmTake newest = film.with(
                film.take(FilmTake.Kind.LINE, film.line.id(), 2, FilmTake.Status.SUCCEEDED, 10L, 2300),
                new FilmTake.With("Vâng ạ.", "v2", null), false, null);

        FilmView.Line line = firstScene().lines().getFirst();

        assertThat(line.sound().url()).isEqualTo(newest.output().objectKey());
        assertThat(line.durationMs()).isEqualTo(2300);
        assertThat(line.words()).isEqualTo("Vâng ạ.");
        assertThat(line.voice()).isEqualTo("v2");
    }

    private void assertSpeakersAndCast() {
        List<FilmView.Scene> scenes = views.of(film.content()).scenes();
        assertThat(scenes).flatExtracting(FilmView.Scene::lines)
                .extracting(FilmView.Line::speakerId, FilmView.Line::voice, FilmView.Line::words)
                .containsExactly(tuple(film.girl.id(), "v1", "Dạ."), tuple(null, "v2", "Trời tối."));
        assertThat(scenes).allSatisfy(scene -> {
            assertThat(scene.characterIds()).containsExactly(film.girl.id());
            assertThat(scene.placeId()).isEqualTo(film.yard.id());
        });
    }

    @Test
    void eachLineNamesItsSpeakerAndVoiceAndEachSceneItsCastBeforeAndAfterTheShoot() {
        signs();
        film.storyboard();
        assertSpeakersAndCast();

        film.takes.clear();
        film.finished();
        assertSpeakersAndCast();
    }

    /** How lines of these lengths sit in the first scene, which lasts 5 seconds. */
    private LineTrack.Fit fit(int... soundsMs) {
        film.takes.clear();
        List<Film.Line> lines = IntStream.rangeClosed(1, soundsMs.length)
                .mapToObj(position -> new Film.Line(UUID.randomUUID(), film.first.id(), position, null, "Dạ.", ""))
                .toList();
        for (int i = 0; i < soundsMs.length; i++) {
            film.take(FilmTake.Kind.LINE, lines.get(i).id(), 1, FilmTake.Status.SUCCEEDED, 10L, soundsMs[i]);
        }
        Film.Content now = film.content();
        return views.of(new Film.Content(now.film(), now.characters(), now.places(), now.scenes(), lines,
                now.takes())).scenes().getFirst().lineFit();
    }

    @Test
    void aSceneTellsWhetherItsLinesFitAndCountsTheGapBetweenTwoOfThem() {
        signs();
        assertThat(firstScene().lineFit()).as("a line without its sound").isNull();

        assertThat(fit(4600)).isEqualTo(LineTrack.Fit.FITS);
        assertThat(fit(2300, 2300)).isEqualTo(LineTrack.Fit.FASTER);
        assertThat(fit(5500)).isEqualTo(LineTrack.Fit.FASTER);
        assertThat(fit(2750, 2750)).isEqualTo(LineTrack.Fit.CUT_WORDS);
    }

    @Test
    void eightScenesAreReadInOrderWithTheirSecondsAndPicturesAndWithClipsOnlyAfterTheShoot() {
        signs();
        List<Integer> seconds = List.of(5, 6, 4, 8, 7, 5, 6, 4);
        film.storyboard();
        seconds.stream().skip(2).forEach(length -> film.done(FilmTake.Kind.PICTURE, film.scene(length).id()));

        List<FilmView.Scene> before = views.of(film.content()).scenes();
        film.shootAgreed = 1000L;
        List<FilmView.Scene> approved = views.of(film.content()).scenes();
        assertThat(views.of(film.content()).status()).isEqualTo(FilmSituation.Status.SHOOTING);
        film.content().scenes().forEach(scene -> film.done(FilmTake.Kind.CLIP, scene.id()));
        List<FilmView.Scene> after = views.of(film.content()).scenes();

        for (List<FilmView.Scene> scenes : List.of(before, approved, after)) {
            assertThat(scenes).extracting(FilmView.Scene::position).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
            assertThat(scenes).extracting(FilmView.Scene::seconds).isEqualTo(seconds);
            assertThat(scenes).allSatisfy(scene -> assertThat(scene.picture().url())
                    .isEqualTo("INLINE/scene-" + scene.position() + ".png"));
        }
        for (List<FilmView.Scene> scenes : List.of(before, approved)) {
            assertThat(scenes).allSatisfy(scene -> {
                assertThat(scene.clip().state()).isEqualTo(FilmSituation.ItemState.PENDING);
                assertThat(scene.clip().url()).isNull();
                assertThat(scene.takes()).isEmpty();
            });
        }
        assertThat(after).allSatisfy(scene -> {
            assertThat(scene.clip().url()).isEqualTo("INLINE/scene-" + scene.position() + ".mp4");
            assertThat(scene.takes()).extracting(FilmView.Take::pictureUrl).containsExactly(scene.picture().url());
        });
    }

    @Test
    void theAnswerHoldsAddressesAndNoKeyOrBucketOfAFile() {
        signs();
        film.recipeVersion = 2;
        film.finished();
        film.preview(film.first, "a red coat");

        String answer = JsonMapper.builder().build().writeValueAsString(views.of(film.content()));

        assertThat(answer).contains("INLINE/scene-1.mp4", "INLINE/scene-1-preview.png", "ATTACHMENT/Đèn.mp4");
        // Every stored file lies under this folder.
        assertThat(film.takes).allSatisfy(take -> assertThat(take.output().objectKey()).startsWith("runs/"));
        assertThat(answer).doesNotContain("runs/", "\"media\"").doesNotContainIgnoringCase("objectKey");
    }

    @Test
    void sheetsAndPlacesCarryTheirPriceAndNoteAndAPictureSaysWhenItIsBehind() {
        signs();
        film.storyboard();
        film.with(film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null),
                new FilmTake.With(null, null, "a red dress"), false, null);
        film.with(film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null),
                new FilmTake.With(null, null, null, "in the rain", List.of()), false, null);
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);
        when(prices.one(any(), any(), anyBoolean())).thenReturn(9L);

        FilmView view = views.of(film.content());

        assertThat(view.characters().getFirst().picture().retryCredits()).isEqualTo(9L);
        assertThat(view.characters().getFirst().picture().note()).isEqualTo("a red dress");
        assertThat(view.places().getFirst().picture().retryCredits()).isEqualTo(9L);
        assertThat(view.scenes().getFirst().picture().behind()).isTrue();
        assertThat(view.characters().getFirst().picture().behind()).isFalse();
        assertThat(view.scenes().getFirst().picture().allScenes()).isEqualTo("in the rain");
    }

    @Test
    void theFinishedFilmPlaysAndDownloadsUnderItsTitleAndALinkIsKept() {
        signs();
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.done(FilmTake.Kind.TRACK, film.id);
        film.done(FilmTake.Kind.CUT, film.id);

        views.of(film.content());
        FilmView view = views.of(film.content());

        assertThat(view.status()).isEqualTo(FilmSituation.Status.DONE);
        assertThat(view.film().playUrl()).isEqualTo("INLINE/Đèn.mp4");
        assertThat(view.film().downloadUrl()).isEqualTo("ATTACHMENT/Đèn.mp4");
        verify(files, times(1)).signForDay(anyString(), anyString(), eq(AssetFiles.Disposition.ATTACHMENT),
                anyString(), any());
    }

    private void assertStillPlays(FilmView view) {
        assertThat(view.film().playUrl()).isEqualTo("INLINE/Đèn.mp4");
        assertThat(view.film().downloadUrl()).isEqualTo("ATTACHMENT/Đèn.mp4");
    }

    @Test
    void aSceneShowsItsTakesOldestFirstAndPlaysTheEarlierClipWhileAnotherIsMadeAndAfterItFailed() {
        signs();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        film.recipeVersion = 2;
        film.finished();
        FilmView.Scene once = views.of(film.content()).scenes().getFirst();
        assertThat(once.clip().retryCredits()).isEqualTo(200L);
        assertThat(once.takes()).hasSize(1);

        FilmTake wished = film.wished(FilmTake.Kind.CLIP, film.first.id());
        assertPlays(FilmSituation.ItemState.PENDING);
        film.with(wished, wished.madeWith(), false, null);
        FilmTake running = film.take(FilmTake.Kind.CLIP, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertPlays(FilmSituation.ItemState.RUNNING);
        assertThat(views.of(film.content()).scenes().getLast().clip().retryCredits())
                .as("another scene meanwhile").isEqualTo(200L);

        film.takes.remove(running);
        film.failed(FilmTake.Kind.CLIP, film.first.id(), 2, "run_timeout", true, false);
        FilmView.Scene failed = assertPlays(FilmSituation.ItemState.DONE);
        assertThat(failed.clip().failureCode()).isEqualTo("run_timeout");
        assertThat(failed.clip().retryCredits()).isEqualTo(200L);
        assertThat(failed.clip().tries()).isEqualTo(2);

        FilmTake third = film.shotAgain(film.first);
        third = film.with(third, new FilmTake.With(null, null, "slowly", null, null), false, null);
        FilmView.Scene shot = views.of(film.content()).scenes().getFirst();
        assertThat(shot.clip().note()).isEqualTo("slowly");
        assertThat(shot.takes()).extracting(FilmView.Take::number).containsExactly(1, 2);
        assertThat(shot.takes()).extracting(FilmView.Take::inUse).containsExactly(false, true);
        assertThat(shot.takes()).extracting(FilmView.Take::note).containsExactly(null, "slowly");
        assertThat(shot.takes().getLast().id()).isEqualTo(third.id());

        film.choose(SceneTakes.made(film.content(), film.first.id()).getFirst());
        assertThat(views.of(film.content()).scenes().getFirst().takes()).extracting(FilmView.Take::inUse)
                .containsExactly(true, false);
        assertThat(views.of(film.content()).rebuild()).isNull();
    }

    private FilmView.Scene firstScene() {
        return views.of(film.content()).scenes().getFirst();
    }

    @Test
    void aClipShowsItsOwnCheckAndTheFilmHowManyAPressWouldLookAt() {
        signs();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        film.recipeVersion = 2;
        assertThat(views.of(film.content()).checkable()).isZero();
        film.finished();
        FilmView before = views.of(film.content());
        assertThat(before.checkable()).isEqualTo(2);
        assertThat(before.scenes()).allSatisfy(scene -> assertThat(scene.takes().getFirst().check()).isNull());

        FilmTake first = film.clip(film.first);
        film.checking(first, Films.NOW);
        film.checked(film.clip(film.second), List.of());
        FilmView checked = views.of(film.content());
        assertThat(checked.checkable()).isZero();
        assertThat(checked.scenes()).extracting(scene -> scene.takes().getFirst().check()).containsExactly(
                new FilmView.Check(SceneCheck.State.CHECKING, List.of(), null),
                new FilmView.Check(SceneCheck.State.CLEAR, List.of(), null));
        assertThat(checked.offers()).isEqualTo(before.offers());
        assertThat(checked.spentCredits()).isEqualTo(before.spentCredits());
        assertThat(checked.status()).isEqualTo(before.status());
        assertThat(checked.scenes()).extracting(FilmView.Scene::clip)
                .isEqualTo(before.scenes().stream().map(FilmView.Scene::clip).toList());

        film.checked(first, null);
        assertThat(firstScene().takes().getFirst().check())
                .isEqualTo(new FilmView.Check(SceneCheck.State.UNKNOWN, List.of(), null));
        assertThat(views.of(film.content()).checkable()).isEqualTo(1);
    }

    @Test
    void aDirectionIsShownForTheClipInUseWhileItsSceneCanBeShotAgain() {
        signs();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        film.recipeVersion = 2;
        film.finished();
        List<SceneCheck.Finding> people = List.of(SceneCheck.Finding.EXTRA_PEOPLE);
        String direction = "Trong cảnh chỉ có Na, đúng như hình mở đầu, từ đầu đến cuối.";
        film.checked(film.clip(film.first), people);
        assertThat(firstScene().takes()).extracting(FilmView.Take::check)
                .containsExactly(new FilmView.Check(SceneCheck.State.PROBLEM, people, direction));

        when(prices.clip(any(), anyBoolean())).thenReturn(null);
        assertThat(firstScene().takes().getFirst().check().direction()).as("no price, no press").isNull();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);

        film.shotAgain(film.first);
        assertThat(firstScene().takes()).extracting(FilmView.Take::check)
                .as("the clip replaced keeps its findings").containsExactly(
                        new FilmView.Check(SceneCheck.State.PROBLEM, people, null), null);
    }

    private void assertPreview(FilmView.Scene scene, FilmSituation.ItemState state, UUID id, String failure) {
        assertThat(scene.preview().drawing().state()).isEqualTo(state);
        assertThat(scene.preview().id()).isEqualTo(id);
        assertThat(scene.preview().drawing().failureCode()).isEqualTo(failure);
        assertThat(scene.preview().drawing().url()).isEqualTo(id == null ? null : "INLINE/scene-1-preview.png");
        // Beside it the picture in use, which a preview never changes.
        assertThat(scene.picture().state()).isEqualTo(FilmSituation.ItemState.DONE);
        assertThat(scene.picture().url()).isEqualTo("INLINE/scene-1.png");
        assertThat(scene.picture().note()).isNull();
        assertThat(scene.picture().failureCode()).isNull();
    }

    @Test
    void aChangeTriedOnAShotSceneIsShownBesideThePictureInUseFromThePressToItsEnd() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(40L);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        film.recipeVersion = 2;
        film.finished();
        assertThat(firstScene().preview()).isNull();
        assertThat(firstScene().changeCredits()).isEqualTo(40L);

        FilmTake first = FilmSituation.newest(film.content(),
                new FilmSituation.Item(FilmTake.Kind.PICTURE, film.first.id())).orElseThrow();
        FilmTake wished = film.with(first, null, true, Films.tried("a hat"));
        FilmView.Scene waiting = firstScene();
        assertPreview(waiting, FilmSituation.ItemState.PENDING, null, null);
        assertThat(waiting.preview().drawing().note()).isEqualTo("a hat");
        assertThat(waiting.changeCredits()).isNull();
        assertThat(waiting.clip().retryCredits()).as("the scene waits").isNull();
        assertThat(views.of(film.content()).scenes().getLast().changeCredits()).isEqualTo(40L);
        film.with(wished, null, false, null);

        film.with(film.failed(FilmTake.Kind.PICTURE, film.first.id(), 2, "image_refused", true, false),
                Films.tried("a hat"), false, null);
        FilmView.Scene failed = firstScene();
        assertPreview(failed, FilmSituation.ItemState.FAILED, null, "image_refused");
        assertThat(failed.changeCredits()).isEqualTo(40L);
        assertThat(failed.picture().tries()).isEqualTo(2);
        assertThat(views.of(film.content()).status()).isEqualTo(FilmSituation.Status.DONE);
        assertThat(views.of(film.content()).failureCode()).isNull();

        FilmTake drawn = film.preview(film.first, "a red coat");
        assertPreview(firstScene(), FilmSituation.ItemState.DONE, drawn.id(), null);
        assertThat(firstScene().preview().drawing().note()).isEqualTo("a red coat");

        film.with(film.failed(FilmTake.Kind.PICTURE, film.first.id(), 4, "picture_unfit", true, false),
                Films.tried("a hat"), false, null);
        assertPreview(firstScene(), FilmSituation.ItemState.DONE, drawn.id(), "picture_unfit");
        assertThat(firstScene().preview().drawing().note()).isEqualTo("a red coat");
        assertThat(firstScene().preview().failedChange()).as("what to ask for again").isEqualTo("a hat");

        film.with(film.shotAgain(film.first),
                new FilmTake.With(null, null, null, null, List.of(drawn.id())), false, null);
        assertThat(firstScene().preview()).as("an earlier failure is over once a clip was shot").isNull();
    }

    @Test
    void aSceneShowsThePictureOfItsClipInUseAndEveryTakeTheOneItOpenedOn() {
        when(files.serves("media")).thenReturn(true);
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> new AssetFileLink(call.getArgument(1), Films.NOW.plus(Duration.ofMinutes(15))));
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(0L, 0L));
        film.recipeVersion = 2;
        film.finished();
        FilmTake drawn = FilmSituation.newest(film.content(),
                new FilmSituation.Item(FilmTake.Kind.PICTURE, film.first.id())).orElseThrow();
        FilmTake preview = film.preview(film.first, "a red coat");
        film.with(film.shotAgain(film.first),
                new FilmTake.With(null, null, null, null, List.of(preview.id())), false, null);

        FilmView.Scene shot = firstScene();
        assertThat(shot.preview()).isNull();
        assertThat(shot.picture().url()).isEqualTo(preview.output().objectKey());
        assertThat(shot.takes()).extracting(FilmView.Take::pictureUrl)
                .containsExactly(drawn.output().objectKey(), preview.output().objectKey());
        assertThat(shot.takes()).extracting(FilmView.Take::change).containsExactly(null, "a red coat");
        assertThat(views.scenePicture(film.content(), film.first)).isEqualTo(preview.output().objectKey());

        film.choose(SceneTakes.made(film.content(), film.first.id()).getFirst());
        assertThat(firstScene().picture().url()).isEqualTo(drawn.output().objectKey());
        assertThat(views.scenePicture(film.content(), film.first)).isEqualTo(drawn.output().objectKey());
    }

    @Test
    void aSceneNamesTheNewLooksItsPictureDoesNotShowAndTheFilmPlaysTheLookOfItsPictures() {
        when(files.serves("media")).thenReturn(true);
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> new AssetFileLink(call.getArgument(1), Films.NOW.plus(Duration.ofMinutes(15))));
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(0L, 0L));
        film.finished();
        FilmSituation.Item girl = new FilmSituation.Item(FilmTake.Kind.CHARACTER, film.girl.id());
        FilmTake before = FilmSituation.newest(film.content(), girl).orElseThrow();
        assertThat(firstScene().newLooks()).isEmpty();

        FilmTake sheet = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null);

        assertThat(firstScene().newLooks()).containsExactly(film.girl.id());
        assertThat(views.playedPicture(film.content(), girl, "Na")).isEqualTo(before.output().objectKey());
        assertThat(views.of(film.content()).characters().getFirst().picture().url())
                .as("its owner sees the new one").isEqualTo(sheet.output().objectKey());

        FilmTake dressed = film.preview(film.first, "a red coat");
        film.with(film.shotAgain(film.first),
                new FilmTake.With(null, null, null, null, List.of(dressed.id())), false, null);
        assertThat(views.of(film.content()).scenes()).extracting(FilmView.Scene::newLooks)
                .containsExactly(List.of(), List.of(film.girl.id()));
        assertThat(views.playedPicture(film.content(), girl, "Na")).isEqualTo(sheet.output().objectKey());
    }

    @Test
    void anotherLookOfAFinishedFilmCostsItsSheetAndAPreviewOfEveryScene() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(40L);
        film.storyboard();
        assertThat(views.of(film.content()).characters().getFirst().lookCredits()).as("before the shoot").isNull();
        film.takes.clear();
        film.finished();

        assertThat(views.of(film.content()).characters().getFirst().lookCredits()).isEqualTo(120L);
        assertThat(views.of(film.content()).characters().getFirst().picture().retryCredits()).isNull();
        assertThat(views.of(film.content()).places().getFirst().lookCredits()).isEqualTo(120L);

        film.take(FilmTake.Kind.CLIP, film.second.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(views.of(film.content()).characters().getFirst().lookCredits())
                .as("a scene that shows it is being shot").isNull();
    }

    @Test
    void aFilmThatStoppedInItsFinishingAboveItsTotalStillLetsAnEarlierClipBeChosen() {
        signs();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 130L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        assertThat(views.of(film.content()).choosable()).as("before a step failed").isFalse();
        film.step(FilmTake.Kind.TRACK);
        film.step(FilmTake.Kind.JOIN);
        film.failed(FilmTake.Kind.MIX, film.id, 1, "run_timeout", true, false);
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(0L, 150L));

        FilmView view = views.of(film.content());

        assertThat(view.choosable()).isTrue();
        assertThat(view.scenes().getFirst().clip().retryCredits()).as("the resume comes first").isNull();
    }

    /** The first scene in this state still plays its first clip, and the film counts both scenes as shot. */
    private FilmView.Scene assertPlays(FilmSituation.ItemState state) {
        FilmView view = views.of(film.content());
        FilmView.Scene scene = view.scenes().getFirst();
        assertThat(scene.clip().state()).isEqualTo(state);
        assertThat(scene.clip().url()).isEqualTo("INLINE/scene-1.mp4");
        assertThat(scene.takes()).singleElement().satisfies(take -> {
            assertThat(take.url()).isEqualTo("INLINE/scene-1.mp4");
            assertThat(take.inUse()).isTrue();
        });
        assertThat(view.progress().clipsDone()).isEqualTo(2);
        assertThat(view.status()).isEqualTo(FilmSituation.Status.DONE);
        if (state != FilmSituation.ItemState.DONE) {
            assertThat(scene.clip().retryCredits()).isNull();
        }
        return scene;
    }

    @Test
    void theEarlierFilmPlaysWhileALineIsReadWhileItIsPutTogetherAndAfterAFailedStep() {
        signs();
        when(prices.rebuild(any(), anyBoolean())).thenReturn(150L);
        film.recipeVersion = 2;
        film.finished();
        assertThat(views.of(film.content()).rebuild()).as("nobody touched it").isNull();

        film.wished(FilmTake.Kind.LINE, film.line.id());
        FilmView reading = views.of(film.content());
        assertThat(reading.status()).isEqualTo(FilmSituation.Status.DONE);
        assertStillPlays(reading);

        film.readAgain(film.line);
        FilmView changed = views.of(film.content());
        assertThat(changed.status()).isEqualTo(FilmSituation.Status.DONE);
        assertThat(changed.offers()).containsExactly(new FilmView.Offer(FilmSituation.Action.REBUILD, 150L));
        assertThat(changed.rebuild()).isEqualTo(new FilmView.Rebuild(150L, 4, null));
        assertStillPlays(changed);

        film.wished(FilmTake.Kind.LINE, film.told.id());
        FilmView held = views.of(film.content());
        assertThat(held.offers()).isEmpty();
        assertThat(held.rebuild()).as("it stays while something is made").isNotNull();
        film.readAgain(film.told);

        FilmTake track = film.take(FilmTake.Kind.TRACK, film.id, 2, FilmTake.Status.RUNNING, null, null);
        FilmView building = views.of(film.content());
        assertThat(building.status()).isEqualTo(FilmSituation.Status.FINISHING);
        assertThat(building.offers()).isEmpty();
        assertThat(building.rebuild()).isEqualTo(new FilmView.Rebuild(150L, 5, null));
        assertStillPlays(building);

        film.takes.remove(track);
        film.failed(FilmTake.Kind.TRACK, film.id, 2, "run_timeout", true, false);
        FilmView failed = views.of(film.content());
        assertThat(failed.status()).isEqualTo(FilmSituation.Status.DONE);
        assertThat(failed.failureCode()).isNull();
        assertThat(failed.rebuild()).isEqualTo(new FilmView.Rebuild(150L, 5, "run_timeout"));
        assertThat(failed.offers()).hasSize(1);
        assertStillPlays(failed);
    }

    @Test
    void twoServersHandOutOneLinkForADayAndANewOneAfterMidnightInVietnam() {
        signs();
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        Instant lateEvening = Instant.parse("2026-12-28T16:59:00Z");
        AtomicReference<Instant> time = new AtomicReference<>(lateEvening);
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> time.get());
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any())).thenAnswer(call -> {
            LocalDate day = LocalDate.ofInstant(time.get(), AssetFiles.DAY_ZONE);
            return new AssetFileLink("signed-for-" + day,
                    day.atStartOfDay(AssetFiles.DAY_ZONE).toInstant().plus(Duration.ofHours(25)));
        });
        FilmViews one = new FilmViews(files, prices, runs, properties, music, media, "media", clock);
        FilmViews other = new FilmViews(files, prices, runs, properties, music, media, "media", clock);

        assertThat(pictureUrl(one)).isEqualTo("signed-for-2026-12-28").isEqualTo(pictureUrl(other));

        time.set(lateEvening.plus(Duration.ofMinutes(2)));
        assertThat(pictureUrl(one)).isEqualTo("signed-for-2026-12-29").isEqualTo(pictureUrl(other));
    }

    private String pictureUrl(FilmViews server) {
        return server.of(film.content()).characters().getFirst().picture().url();
    }

    @Test
    void aCardShowsItsWordsAndNoClipToMakeAndCountsInNoCounterOfTheShoot() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(40L);
        film.done(FilmTake.Kind.PICTURE, film.card(3, "Nửa đêm.").id());
        film.storyboard();

        FilmView board = views.of(film.content());

        assertThat(board.scenes()).extracting(FilmView.Scene::cardText).containsExactly(null, null, "Nửa đêm.");
        assertThat(board.scenes()).extracting(FilmView.Scene::cardTextOpen).containsExactly(false, false, true);
        FilmView.Scene card = board.scenes().getLast();
        assertThat(card.picture().url()).isEqualTo("INLINE/scene-3.png");
        assertThat(card.picture().retryCredits()).isEqualTo(40L);
        assertThat(card.clip()).isEqualTo(new FilmView.Item(FilmSituation.ItemState.DONE, null, null, null, null, 0,
                null, false, null));
        assertThat(board.progress()).isEqualTo(new FilmView.Progress(7, 7, 0, 2));
    }

    @Test
    void aCardOfAFinishedFilmIsClosedAndLeftOutOfWhatWasShot() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(40L);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        film.recipeVersion = 2;
        film.done(FilmTake.Kind.PICTURE, film.card(3, "Nửa đêm.").id());
        film.finished();
        film.take(FilmTake.Kind.PLACE, film.yard.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null);

        FilmView view = views.of(film.content());

        assertThat(view.status()).isEqualTo(FilmSituation.Status.DONE);
        assertThat(view.progress().clipsDone()).isEqualTo(2);
        assertThat(view.progress().clipsTotal()).isEqualTo(2);
        FilmView.Scene card = view.scenes().getLast();
        assertThat(card.picture().url()).isEqualTo("INLINE/scene-3.png");
        assertThat(card.picture().retryCredits()).isNull();
        assertThat(card.picture().behind()).isFalse();
        assertThat(card.cardText()).isEqualTo("Nửa đêm.");
        assertThat(card.cardTextOpen()).isFalse();
        assertThat(card.clip().retryCredits()).isNull();
        assertThat(card.takes()).isEmpty();
        assertThat(card.preview()).isNull();
        assertThat(card.changeCredits()).isNull();
        assertThat(card.newLooks()).as("nothing of a card can take the new look along").isEmpty();
        assertThat(firstScene().newLooks()).containsExactly(film.yard.id());
        assertThat(firstScene().changeCredits()).isEqualTo(40L);
    }

    @Test
    void theLookOfAPlaceAfterTheShootIsPricedWithoutTheCardsAndNotOfferedForAPlaceOnlyTheyShow() {
        signs();
        when(prices.one(any(), any(), anyBoolean())).thenReturn(40L);
        var river = film.place("river");
        film.done(FilmTake.Kind.PLACE, river.id());
        film.done(FilmTake.Kind.PICTURE, film.card(3, "Nửa đêm.").id());
        film.done(FilmTake.Kind.PICTURE, film.card(river, 3, "Sáng hôm sau.").id());
        film.finished();

        assertThat(views.of(film.content()).places()).extracting(FilmView.Entry::lookCredits)
                .containsExactly(120L, null);
    }
}

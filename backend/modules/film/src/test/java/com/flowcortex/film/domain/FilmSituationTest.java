package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.FilmSituation.Action;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmSituation.ItemState;
import com.flowcortex.film.domain.FilmSituation.Move;
import com.flowcortex.film.domain.FilmSituation.Offer;
import com.flowcortex.film.domain.FilmSituation.Status;
import com.flowcortex.film.domain.FilmTake.Kind;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What may start next, what a film's status is and what a member may press. */
class FilmSituationTest {

    private final Films film = new Films();

    private FilmSituation now() {
        return FilmSituation.of(film.content(), 100L, 500L);
    }

    private Item sheet() {
        return new Item(Kind.CHARACTER, film.girl.id());
    }

    private Item place() {
        return new Item(Kind.PLACE, film.yard.id());
    }

    private Item picture(Film.Scene scene) {
        return new Item(Kind.PICTURE, scene.id());
    }

    private Item line(Film.Line line) {
        return new Item(Kind.LINE, line.id());
    }

    private Item clip(Film.Scene scene) {
        return new Item(Kind.CLIP, scene.id());
    }

    @Test
    void everythingWhoseSourcesAreMadeStartsSideBySideAndPicturesWaitForTheirSheetsAndPlace() {
        assertThat(now().next()).containsExactly(sheet(), place(), line(film.line), line(film.told));

        film.done(Kind.CHARACTER, film.girl.id());
        assertThat(now().next()).containsExactly(place(), line(film.line), line(film.told));

        film.done(Kind.PLACE, film.yard.id());
        assertThat(now().next()).containsExactly(picture(film.first), picture(film.second), line(film.line),
                line(film.told));
    }

    @Test
    void anItemUnderWayIsNotStartedAgainAndTheOthersStartBesideIt() {
        film.take(Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.RUNNING, null, null);

        assertThat(now().move()).isEqualTo(Move.START);
        assertThat(now().next()).containsExactly(place(), line(film.line), line(film.told));
        assertThat(now().status()).isEqualTo(Status.DRAFTING);
        assertThat(now().offers()).isEmpty();
    }

    @Test
    void aWholeStoryboardOffersTheShoot() {
        film.storyboard();

        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).containsExactly(new Offer(Action.SHOOT, 500L));
    }

    @Test
    void aStoryboardItemIsRepeatedOnceByItselfThenItsPicturesWaitAndTheRestGoesOn() {
        film.failed(Kind.PLACE, film.yard.id(), 1, "run_timeout", true, false);

        assertThat(FilmSituation.state(film.content(), place())).isEqualTo(ItemState.PENDING);
        film.done(Kind.CHARACTER, film.girl.id());
        assertThat(now().next()).as("the place alone again, and no picture that shows it")
                .containsExactly(place(), line(film.line), line(film.told));

        film.failed(Kind.PLACE, film.yard.id(), 2, "run_timeout", true, false);

        assertThat(FilmSituation.state(film.content(), place())).isEqualTo(ItemState.FAILED);
        assertThat(now().next()).containsExactly(line(film.line), line(film.told));

        film.done(Kind.LINE, film.line.id());
        film.done(Kind.LINE, film.told.id());

        assertThat(now().move()).isEqualTo(Move.REST);
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 100L));
    }

    @Test
    void thePicturesThatWaitedStartOnceTheirFailedPlaceIsMadeAgain() {
        film.done(Kind.CHARACTER, film.girl.id());
        film.failed(Kind.PLACE, film.yard.id(), 1, "run_timeout", true, false);
        film.failed(Kind.PLACE, film.yard.id(), 2, "run_timeout", true, true);
        assertThat(now().next()).as("a press asked for the place again")
                .containsExactly(place(), line(film.line), line(film.told));

        film.take(Kind.PLACE, film.yard.id(), 3, FilmTake.Status.SUCCEEDED, 10L, null);

        assertThat(now().next()).containsExactly(picture(film.first), picture(film.second), line(film.line),
                line(film.told));
    }

    @Test
    void aTryThatNeverGotARunIsNotRepeatedByItself() {
        film.failed(Kind.PLACE, film.yard.id(), 1, "source_missing", false, false);

        assertThat(FilmSituation.state(film.content(), place())).isEqualTo(ItemState.FAILED);
        assertThat(now().next()).containsExactly(sheet(), line(film.line), line(film.told));
    }

    @Test
    void missingCreditsARisenPriceOrALostStartStartNothingNew() {
        for (String code : new String[] {"insufficient_credits", "price_changed", "start_lost"}) {
            film.takes.clear();
            film.failed(Kind.PLACE, film.yard.id(), 1, code, !"start_lost".equals(code), false);

            assertThat(now().next()).as(code).isEmpty();
            assertThat(now().offers()).as(code).containsExactly(new Offer(Action.RESUME, 100L));
        }
    }

    @Test
    void aTryAPressAskedForAgainStartsLikeAFirstOne() {
        film.failed(Kind.PLACE, film.yard.id(), 2, "insufficient_credits", true, true);

        assertThat(FilmSituation.state(film.content(), place())).isEqualTo(ItemState.PENDING);
        assertThat(now().next()).contains(place());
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
    void afterTheShootTheClipsStartTogetherThenTheFinishingRuns() {
        film.storyboard();
        film.shootAgreed = 1000L;

        assertThat(now().next()).containsExactly(clip(film.first), clip(film.second));
        assertThat(now().status()).isEqualTo(Status.SHOOTING);
        film.done(Kind.CLIP, film.first.id());
        assertThat(now().next()).containsExactly(clip(film.second));
        film.done(Kind.CLIP, film.second.id());
        assertThat(now().next()).containsExactly(new Item(Kind.TRACK, film.id));
        assertThat(now().status()).isEqualTo(Status.FINISHING);
        film.done(Kind.TRACK, film.id);
        assertThat(now().next()).containsExactly(new Item(Kind.CUT, film.id));
        film.done(Kind.CUT, film.id);
        assertThat(now().status()).isEqualTo(Status.DONE);
        assertThat(now().offers()).isEmpty();
    }

    /** Every clip of a film of the second recipe made. */
    private void shotInFourSteps() {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(Kind.CLIP, film.first.id());
        film.done(Kind.CLIP, film.second.id());
    }

    private Item finishing(Kind kind) {
        return new Item(kind, film.id);
    }

    @Test
    void theVoiceTrackAndTheJoinStartTogetherThenTheMixThenTheCaptions() {
        shotInFourSteps();

        assertThat(now().next()).containsExactly(finishing(Kind.TRACK), finishing(Kind.JOIN));
        assertThat(now().status()).isEqualTo(Status.FINISHING);
        film.done(Kind.JOIN, film.id);
        assertThat(now().next()).containsExactly(finishing(Kind.TRACK));
        film.done(Kind.TRACK, film.id);
        assertThat(now().next()).containsExactly(finishing(Kind.MIX));
        film.done(Kind.MIX, film.id);
        assertThat(now().next()).containsExactly(finishing(Kind.CUT));
        film.done(Kind.CUT, film.id);
        assertThat(now().status()).isEqualTo(Status.DONE);
    }

    @Test
    void noMixStartsWhileALineUnderTheVoiceTrackIsAskedForAgain() {
        shotInFourSteps();
        film.done(Kind.JOIN, film.id);
        film.done(Kind.TRACK, film.id);
        film.with(film.take(Kind.LINE, film.line.id(), 2, FilmTake.Status.SUCCEEDED, 10L, 1500), null, true, null);

        assertThat(now().next()).containsExactly(line(film.line));
        assertThat(FilmSituation.shootAtWork(film.content(), 500L)).as("the mix is not startable").isFalse();
    }

    @Test
    void theVoiceTrackRecordsTheTriesOfItsLinesAndTheMixThoseOfItsTwoSources() {
        shotInFourSteps();
        List<UUID> lines = List.of(FilmSituation.newest(film.content(), line(film.line)).orElseThrow().id(),
                FilmSituation.newest(film.content(), line(film.told)).orElseThrow().id());

        assertThat(FilmSituation.toMake(film.content(), finishing(Kind.TRACK)).sources())
                .containsExactlyElementsOf(lines);
        assertThat(FilmSituation.toMake(film.content(), finishing(Kind.JOIN)).sources()).hasSize(2);
        film.done(Kind.JOIN, film.id);
        film.done(Kind.TRACK, film.id);
        assertThat(FilmSituation.toMake(film.content(), finishing(Kind.MIX)).sources()).containsExactly(
                FilmSituation.newest(film.content(), finishing(Kind.JOIN)).orElseThrow().id(),
                FilmSituation.newest(film.content(), finishing(Kind.TRACK)).orElseThrow().id());
    }

    @Test
    void aFailedClipIsNeverRepeatedAndLeavesTheOthersStartable() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.take(Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);

        assertThat(now().next()).containsExactly(clip(film.second));
        assertThat(now().status()).isEqualTo(Status.SHOOTING);

        film.done(Kind.CLIP, film.second.id());
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 500L));
    }

    /** Holds without the limits of this change: a result wins over a later failure. */
    @Test
    void aResultSurvivesALaterFailure() {
        film.done(Kind.PLACE, film.yard.id());
        film.failed(Kind.PLACE, film.yard.id(), 2, "run_timeout", true, false);

        assertThat(FilmSituation.state(film.content(), place())).isEqualTo(ItemState.DONE);
    }

    @Test
    void aFailedFinishFailsTheFilm() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(Kind.CLIP, film.first.id());
        film.done(Kind.CLIP, film.second.id());
        film.done(Kind.TRACK, film.id);
        film.take(Kind.CUT, film.id, 1, FilmTake.Status.FAILED, 0L, null);

        assertThat(now().status()).isEqualTo(Status.FAILED);
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 500L));
    }

    @Test
    void aFailedClipCanBeShotAgainOnlyWhileNothingStopsTheFilmAndTheTotalCoversIt() {
        film.storyboard();
        film.shootAgreed = 500L;
        film.take(Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        film.take(Kind.CLIP, film.second.id(), 1, FilmTake.Status.RUNNING, null, null);

        assertThat(FilmSituation.reshootable(film.content(), film.first.id(), 500L)).isTrue();
        assertThat(FilmSituation.reshootable(film.content(), film.first.id(), 501L)).isFalse();
        assertThat(FilmSituation.reshootable(film.content(), film.second.id(), 500L)).isFalse();

        film.takes.removeIf(take -> take.status() == FilmTake.Status.RUNNING);
        film.failed(Kind.CLIP, film.second.id(), 1, "insufficient_credits", false, false);
        assertThat(FilmSituation.reshootable(film.content(), film.first.id(), 500L)).isFalse();
    }

    @Test
    void aMadeLineAskedForAgainStartsAndAFailedChangeLeavesItsOldWordsAndVoice() {
        film.storyboard();
        FilmTake.With first = new FilmTake.With("Dạ.", "v1", null);
        FilmTake made = FilmSituation.newest(film.content(), line(film.line)).orElseThrow();
        film.with(made, first, true, new FilmTake.With("Vâng ạ.", "v2", null));

        assertThat(FilmSituation.state(film.content(), line(film.line))).isEqualTo(ItemState.PENDING);
        assertThat(FilmSituation.with(film.content(), line(film.line)).words()).isEqualTo("Vâng ạ.");
        assertThat(now().next()).containsExactly(line(film.line));
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).isEmpty();

        film.with(film.failed(Kind.LINE, film.line.id(), 2, "run_timeout", true, false),
                new FilmTake.With("Vâng ạ.", "v2", null), false, null);

        assertThat(FilmSituation.state(film.content(), line(film.line))).isEqualTo(ItemState.DONE);
        assertThat(FilmSituation.with(film.content(), line(film.line))).isEqualTo(first);
        assertThat(now().offers()).containsExactly(new Offer(Action.SHOOT, 500L));
    }

    @Test
    void aBoardStaysWhileAMadePictureIsDrawnAgainAndTheShootIsNotOffered() {
        film.storyboard();
        film.take(Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);

        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().move()).isEqualTo(Move.WAIT);
        assertThat(now().offers()).isEmpty();
    }

    @Test
    void aMadeItemAboveTheAgreedPriceStartsSoThatItEndsAndAnUnmadeOneDoesNot() {
        film.storyboard();
        film.ceiling = 60L;
        FilmTake made = FilmSituation.newest(film.content(), picture(film.first)).orElseThrow();
        film.with(made, null, true, null);

        assertThat(now().move()).isEqualTo(Move.START);
        assertThat(now().next()).containsExactly(picture(film.first));
        assertThat(FilmSituation.of(film.content(), null, null).move()).isEqualTo(Move.REST);

        film.takes.removeIf(take -> take.kind() == Kind.PICTURE);
        assertThat(now().move()).isEqualTo(Move.REST);
    }

    private FilmTake newest(Item item) {
        return FilmSituation.newest(film.content(), item).orElseThrow();
    }

    @Test
    void aPictureWaitsWhileOneOfItsSheetsIsBeingReplaced() {
        film.done(Kind.CHARACTER, film.girl.id());
        film.done(Kind.PLACE, film.yard.id());
        film.with(newest(sheet()), null, true, null);

        assertThat(now().next()).containsExactly(sheet(), line(film.line), line(film.told));

        film.take(Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(now().next()).containsExactly(line(film.line), line(film.told));
    }

    @Test
    void nothingIsChangedThatWouldMixAnOldSheetWithANewPicture() {
        film.storyboard();
        film.take(Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);

        assertThat(FilmSituation.redoable(film.content(), sheet(), 100L, 500L)).isFalse();
        assertThat(FilmSituation.redoable(film.content(), picture(film.second), 100L, 500L)).isTrue();

        film.takes.removeIf(take -> take.status() == FilmTake.Status.RUNNING);
        film.take(Kind.PLACE, film.yard.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(FilmSituation.redoable(film.content(), picture(film.second), 100L, 500L)).isFalse();
        assertThat(FilmSituation.redoable(film.content(), line(film.line), 100L, 500L)).isTrue();
    }

    @Test
    void aPictureIsBehindOnceAnotherPictureOfASourceIsInUse() {
        film.storyboard();
        FilmTake place = newest(place());
        assertThat(FilmSituation.behind(film.content(), picture(film.first))).isFalse();
        FilmTake old = newest(sheet());

        // With no record of its sources the picture was drawn from the first of each.
        FilmTake redrawn = film.take(Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);
        assertThat(FilmSituation.behind(film.content(), picture(film.first))).isTrue();

        FilmTake made = film.with(newest(picture(film.first)),
                new FilmTake.With(null, null, null, null, List.of(redrawn.id(), place.id())), false, null);
        assertThat(FilmSituation.behind(film.content(), picture(film.first))).isFalse();
        film.with(made, new FilmTake.With(null, null, null, null, List.of(old.id(), place.id())), false, null);
        assertThat(FilmSituation.behind(film.content(), picture(film.first))).isTrue();

        film.shootAgreed = 1000L;
        film.done(Kind.CLIP, film.first.id());
        assertThat(FilmSituation.behind(film.content(), picture(film.first))).isFalse();
    }

    @Test
    void afterTheShootOnlyWhatItHasNotUsedIsChangedAndTheChangeGoesBeforeAnyClip() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.take(Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        FilmTake running = film.take(Kind.CLIP, film.second.id(), 1, FilmTake.Status.RUNNING, null, null);

        assertThat(FilmSituation.redoable(film.content(), picture(film.first), 100L, 500L)).isFalse();

        film.takes.remove(running);
        film.done(Kind.CLIP, film.second.id());
        assertThat(FilmSituation.redoable(film.content(), picture(film.first), 100L, 500L)).isTrue();
        assertThat(FilmSituation.redoable(film.content(), line(film.line), 100L, 500L)).isTrue();
        assertThat(FilmSituation.redoable(film.content(), picture(film.second), 100L, 500L)).isFalse();
        assertThat(FilmSituation.redoable(film.content(), sheet(), 100L, 500L)).isFalse();
        assertThat(FilmSituation.redoable(film.content(), place(), 100L, 500L)).isFalse();

        // Asked for again: the picture alone starts, and the board shows while it is made.
        film.with(newest(picture(film.first)), null, true, null);
        assertThat(now().next()).containsExactly(picture(film.first));
        assertThat(now().status()).isEqualTo(Status.STORYBOARD);
        assertThat(now().offers()).isEmpty();

        film.take(Kind.PICTURE, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);
        assertThat(now().next()).isEmpty();
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 500L));
    }

    @Test
    void anUnknownPriceStartsNothing() {
        FilmSituation unknown = FilmSituation.of(film.content(), null, null);

        assertThat(unknown.move()).isEqualTo(Move.REST);
        assertThat(unknown.offers()).containsExactly(new Offer(Action.STORYBOARD, null));
    }

    private void captioned() {
        film.recipeVersion = 2;
        film.finished();
    }

    /** With everything made nothing is left to pay but the rebuild. */
    private FilmSituation finishedNow() {
        return FilmSituation.of(film.content(), 0L, 0L, 150L);
    }

    @Test
    void aFinishedFilmNobodyTouchedOffersNothing() {
        captioned();

        assertThat(FilmSituation.toBuild(film.content())).isEmpty();
        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().move()).isEqualTo(Move.REST);
        assertThat(finishedNow().offers()).isEmpty();
    }

    @Test
    void aLineReadAgainOffersToMakeTheVoiceTrackTheMixAndTheFilmAgainAndNotTheJoin() {
        captioned();
        film.readAgain(film.line);

        assertThat(FilmSituation.toBuild(film.content()))
                .containsExactly(finishing(Kind.TRACK), finishing(Kind.MIX), finishing(Kind.CUT));
        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().offers()).containsExactly(new Offer(Action.REBUILD, 150L));
    }

    @Test
    void anotherClipInUseIsJoinedAgainAndTheClipOfTheRecordPutBackOffersNothing() {
        captioned();
        film.take(Kind.CLIP, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);

        assertThat(FilmSituation.toBuild(film.content()))
                .containsExactly(finishing(Kind.JOIN), finishing(Kind.MIX), finishing(Kind.CUT));
        film.readAgain(film.line);
        assertThat(FilmSituation.toBuild(film.content())).hasSize(4);

        film.takes.removeIf(take -> take.tryNumber() == 2);
        assertThat(FilmSituation.toBuild(film.content())).isEmpty();
    }

    @Test
    void aFilmFinishedBeforeItsSourcesWereRecordedIsOutOfDateOnlyAfterALaterLine() {
        for (int recipe : new int[] {1, 2}) {
            film.takes.clear();
            film.recipeVersion = recipe;
            film.finished();
            for (FilmTake take : List.copyOf(film.takes)) {
                film.with(take, null, false, null);
            }
            assertThat(FilmSituation.toBuild(film.content())).as("recipe %s", recipe).isEmpty();

            film.readAgain(film.line);

            assertThat(FilmSituation.toBuild(film.content())).as("recipe %s", recipe)
                    .containsExactlyElementsOf(recipe == 1
                            ? List.of(finishing(Kind.TRACK), finishing(Kind.CUT))
                            : List.of(finishing(Kind.TRACK), finishing(Kind.MIX), finishing(Kind.CUT)));
        }
    }

    @Test
    void aFilmRecordsWhatItWasPutTogetherFrom() {
        film.finished();
        assertThat(newest(finishing(Kind.CUT)).madeWith().sources()).containsExactly(
                newest(finishing(Kind.TRACK)).id(), newest(clip(film.first)).id(), newest(clip(film.second)).id());

        film.takes.clear();
        captioned();
        assertThat(newest(finishing(Kind.CUT)).madeWith().sources())
                .containsExactly(newest(finishing(Kind.MIX)).id());
    }

    @Test
    void aRebuildMakesItsStepsInOrderAndNoneFromAnEarlierSource() {
        captioned();
        film.readAgain(film.line);
        for (Kind kind : new Kind[] {Kind.TRACK, Kind.JOIN, Kind.MIX, Kind.CUT}) {
            film.wished(kind, film.id);
        }

        assertThat(now().next()).containsExactly(finishing(Kind.TRACK), finishing(Kind.JOIN));
        assertThat(now().status()).isEqualTo(Status.FINISHING);
        assertThat(now().offers()).isEmpty();

        film.step(Kind.JOIN);
        assertThat(now().next()).containsExactly(finishing(Kind.TRACK));
        film.step(Kind.TRACK);
        assertThat(now().next()).as("not the captions, although an earlier mix is there")
                .containsExactly(finishing(Kind.MIX));
        FilmTake mixing = film.take(Kind.MIX, film.id, 2, FilmTake.Status.RUNNING, null, null);
        assertThat(now().next()).isEmpty();
        assertThat(now().move()).isEqualTo(Move.WAIT);
        film.takes.remove(mixing);
        film.step(Kind.MIX);
        assertThat(now().next()).containsExactly(finishing(Kind.CUT));
        film.step(Kind.CUT);
        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().offers()).isEmpty();
    }

    @Test
    void afterAFailedStepNoLaterOneStartsFromTheEarlierSourceEvenWhileItIsWished() {
        captioned();
        film.readAgain(film.line);
        film.failed(Kind.TRACK, film.id, 2, "run_timeout", true, false);
        film.wished(Kind.MIX, film.id);
        film.wished(Kind.CUT, film.id);
        assertThat(now().next()).isEmpty();

        film.with(newest(finishing(Kind.MIX)), newest(finishing(Kind.MIX)).madeWith(), false, null);
        assertThat(now().next()).as("the captions of a mix that is out of date").isEmpty();

        film.with(newest(finishing(Kind.CUT)), newest(finishing(Kind.CUT)).madeWith(), false, null);
        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().offers()).containsExactly(new Offer(Action.REBUILD, 150L));
    }

    @Test
    void aFilmOfTheFirstRecipeIsNotJoinedAgainUnderItsEarlierVoiceTrack() {
        film.finished();
        film.readAgain(film.line);
        film.wished(Kind.TRACK, film.id);
        film.wished(Kind.CUT, film.id);

        assertThat(now().next()).containsExactly(finishing(Kind.TRACK));
        film.step(Kind.TRACK);
        assertThat(now().next()).containsExactly(finishing(Kind.CUT));
    }

    @Test
    void aFinishedFilmStaysDoneWhileALineIsReadAndOffersNoRebuildUntilThen() {
        captioned();
        film.readAgain(film.line);
        film.wished(Kind.LINE, film.told.id());

        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().next()).containsExactly(line(film.told));
        assertThat(finishedNow().offers()).isEmpty();
        assertThat(FilmSituation.of(film.content(), null, null, null).offers()).as("a wish that cannot start yet")
                .isEmpty();

        film.take(Kind.LINE, film.told.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().move()).isEqualTo(Move.WAIT);
        assertThat(finishedNow().offers()).isEmpty();
    }

    /** The run of a line given up long ago can be found made while the film is put together. */
    @Test
    void aWishedMixWhoseVoiceTrackWentOutOfDateIsOfferedAgainInsteadOfWaitingForEver() {
        captioned();
        film.readAgain(film.line);
        film.step(Kind.TRACK);
        film.wished(Kind.MIX, film.id);
        film.wished(Kind.CUT, film.id);
        film.readAgain(film.told);

        assertThat(finishedNow().move()).isEqualTo(Move.REST);
        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().offers()).containsExactly(new Offer(Action.REBUILD, 150L));
        assertThat(FilmSituation.of(film.content(), 0L, null, null).offers()).as("while no price is known").isEmpty();
    }

    @Test
    void theLinesOfAFinishedFilmAreOpenButNotWhileItIsPutTogether() {
        captioned();
        assertThat(FilmSituation.redoable(film.content(), line(film.line), 0L, 0L)).isTrue();
        assertThat(FilmSituation.redoable(film.content(), picture(film.first), 0L, 0L)).isFalse();
        assertThat(FilmSituation.redoable(film.content(), sheet(), 0L, 0L)).isFalse();

        film.readAgain(film.line);
        film.wished(Kind.CUT, film.id);
        assertThat(FilmSituation.redoable(film.content(), line(film.line), 0L, 0L)).isFalse();
        assertThat(FilmSituation.redoable(film.content(), line(film.line), 0L, null))
                .as("a rebuild that waits for its price").isFalse();

        film.take(Kind.CUT, film.id, 2, FilmTake.Status.RUNNING, null, null);
        assertThat(FilmSituation.redoable(film.content(), line(film.line), 0L, 0L)).isFalse();
    }

    @Test
    void aFilmThatFailedAfterItsVoiceTrackKeepsItsLinesClosed() {
        shotInFourSteps();
        film.step(Kind.TRACK);
        film.failed(Kind.JOIN, film.id, 1, "run_timeout", true, false);

        assertThat(FilmSituation.redoable(film.content(), line(film.line), 0L, 100L)).isFalse();
        assertThat(now().status()).isEqualTo(Status.FAILED);
    }

    /** The run of a line given up long ago can be found made after the voice track was. */
    @Test
    void anUnfinishedFilmWhoseVoiceTrackIsOutOfDateIsResumedInsteadOfWaitingForEver() {
        shotInFourSteps();
        film.step(Kind.JOIN);
        film.step(Kind.TRACK);
        film.readAgain(film.line);

        assertThat(now().next()).as("no mix from the earlier voice track").isEmpty();
        assertThat(now().offers()).containsExactly(new Offer(Action.RESUME, 500L));
        assertThat(FilmSituation.left(film.content(), finishing(Kind.TRACK))).isTrue();
        assertThat(FilmSituation.left(film.content(), finishing(Kind.JOIN))).isFalse();

        film.wished(Kind.TRACK, film.id);
        assertThat(now().next()).containsExactly(finishing(Kind.TRACK));
    }

    /** Twelve scenes, the fourth of them a card, with the storyboard made and the shoot begun. */
    private Film.Scene shootingWithACard() {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(Kind.PICTURE, film.scene(5).id());
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.done(Kind.PICTURE, card.id());
        for (int position = 5; position <= 12; position++) {
            film.done(Kind.PICTURE, film.scene(5).id());
        }
        return card;
    }

    private Film.Scene shotWithACard() {
        Film.Scene card = shootingWithACard();
        film.content().castScenes().forEach(scene -> film.done(Kind.CLIP, scene.id()));
        return card;
    }

    @Test
    void ofTwelveScenesWithOneCardElevenAreShotAndTheJoinReadsThePictureOfTheCardInItsPlace() {
        Film.Scene card = shootingWithACard();

        List<Item> clips = FilmSituation.shootItems(film.content()).stream()
                .filter(item -> item.kind() == Kind.CLIP).toList();
        assertThat(clips).hasSize(11).doesNotContain(clip(card));

        List<Item> shots = FilmSituation.sources(film.content(), finishing(Kind.JOIN));
        assertThat(shots).hasSize(12);
        assertThat(shots.get(3)).isEqualTo(picture(card));
        assertThat(shots).filteredOn(shot -> shot.kind() == Kind.CLIP).containsExactlyElementsOf(clips);
        assertThat(FilmSituation.storyboardItems(film.content())).contains(picture(card));
    }

    @Test
    void theFinishingStartsWithElevenClipsAndThePictureOfTheCard() {
        shootingWithACard();
        List<Film.Scene> cast = film.content().castScenes();
        cast.subList(0, 10).forEach(scene -> film.done(Kind.CLIP, scene.id()));
        assertThat(now().status()).isEqualTo(Status.SHOOTING);
        assertThat(now().next()).containsExactly(clip(cast.getLast()));

        film.done(Kind.CLIP, cast.getLast().id());

        assertThat(now().status()).isEqualTo(Status.FINISHING);
        assertThat(now().next()).containsExactly(finishing(Kind.TRACK), finishing(Kind.JOIN));
    }

    @Test
    void nothingOfTheFinishingStartsWhileACardHasNoPicture() {
        shotInFourSteps();
        assertThat(now().next()).containsExactly(finishing(Kind.TRACK), finishing(Kind.JOIN));

        film.card(3, "Nửa đêm.");

        assertThat(now().next()).isEmpty();
    }

    @Test
    void aCardBeingRedrawnHoldsTheJoinAndMakesNothingElseOutOfDate() {
        Film.Scene card = shotWithACard();
        film.step(Kind.TRACK);
        film.failed(Kind.JOIN, film.id, 1, "run_timeout", true, false);
        assertThat(FilmSituation.redoable(film.content(), picture(card), 0L, 100L)).isTrue();
        assertThat(FilmSituation.redoable(film.content(), picture(film.first), 0L, 100L)).isFalse();

        film.wished(Kind.PICTURE, card.id());
        film.wished(Kind.JOIN, film.id);
        assertThat(now().next()).containsExactly(picture(card));
        FilmTake drawing = film.take(Kind.PICTURE, card.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(now().next()).isEmpty();
        assertThat(now().offers()).isEmpty();

        film.takes.remove(drawing);
        FilmTake redrawn = film.take(Kind.PICTURE, card.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null);
        assertThat(now().next()).containsExactly(finishing(Kind.JOIN));
        assertThat(FilmSituation.stale(film.content(), finishing(Kind.TRACK))).isFalse();
        assertThat(FilmSituation.toMake(film.content(), finishing(Kind.JOIN)).sources()).hasSize(12)
                .contains(redrawn.id());
    }

    @Test
    void aCardIsClosedOnceTheFilmWasJoined() {
        Film.Scene card = shotWithACard();
        film.step(Kind.TRACK);
        assertThat(FilmSituation.behind(film.content(), picture(card))).isFalse();
        film.take(Kind.PLACE, film.yard.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null);
        assertThat(FilmSituation.behind(film.content(), picture(card))).as("another place in use").isTrue();

        film.step(Kind.JOIN);
        film.failed(Kind.MIX, film.id, 1, "run_timeout", true, false);

        assertThat(FilmSituation.redoable(film.content(), picture(card), 0L, 100L)).isFalse();
        assertThat(FilmSituation.behind(film.content(), picture(card))).isFalse();
    }

    @Test
    void theWordsOfACardAreOpenFromTheFirstWholeStoryboardOnAndClosedOnceTheShootBegan() {
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.storyboard();
        assertThat(FilmSituation.cardTextOpen(film.content(), card)).as("its picture is not made").isFalse();

        film.done(Kind.PICTURE, card.id());
        assertThat(FilmSituation.cardTextOpen(film.content(), card)).isTrue();
        assertThat(FilmSituation.cardTextOpen(film.content(), film.first)).as("a cast scene").isFalse();

        film.ceiling = null;
        assertThat(FilmSituation.cardTextOpen(film.content(), card)).as("back from the Trash").isTrue();
        film.take(Kind.PICTURE, card.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(FilmSituation.cardTextOpen(film.content(), card)).as("no picture holds the words").isTrue();

        film.shootAgreed = 0L;
        assertThat(FilmSituation.cardTextOpen(film.content(), card)).as("the shoot began").isFalse();
    }

    @Test
    void aFinishedFilmWithACardIsDoneAndOffersNothing() {
        Film.Scene card = shotWithACard();
        for (Kind step : List.of(Kind.TRACK, Kind.JOIN, Kind.MIX, Kind.CUT)) {
            film.step(step);
        }

        assertThat(finishedNow().status()).isEqualTo(Status.DONE);
        assertThat(finishedNow().offers()).isEmpty();
        assertThat(FilmSituation.toBuild(film.content())).isEmpty();
        assertThat(FilmSituation.redoable(film.content(), picture(card), 0L, 0L)).isFalse();
    }
}

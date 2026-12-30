package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.FilmSituation.Action;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmSituation.Move;
import com.flowcortex.film.domain.FilmSituation.Offer;
import com.flowcortex.film.domain.FilmSituation.Status;
import com.flowcortex.film.domain.FilmTake.Kind;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which clip of a scene is in use in every order of events, and when more of them can be shot. */
class SceneTakesTest {

    private final Films film = new Films();

    private Item clip(Film.Scene scene) {
        return new Item(Kind.CLIP, scene.id());
    }

    private Item finishing(Kind kind) {
        return new Item(kind, film.id);
    }

    private FilmTake newest(Item item) {
        return FilmSituation.newest(film.content(), item).orElseThrow();
    }

    private int inUse() {
        return FilmSituation.result(film.content(), clip(film.first)).orElseThrow().tryNumber();
    }

    private FilmTake take(int number) {
        return SceneTakes.made(film.content(), film.first.id()).stream()
                .filter(it -> it.tryNumber() == number).findFirst().orElseThrow();
    }

    /** Try {@code number} of the first scene, under way. */
    private FilmTake running(int number) {
        return film.take(Kind.CLIP, film.first.id(), number, FilmTake.Status.RUNNING, null, null);
    }

    private void ends(FilmTake running, FilmTake.Status status) {
        film.takes.remove(running);
        if (status == FilmTake.Status.SUCCEEDED) {
            film.take(Kind.CLIP, running.itemId(), running.tryNumber(), status, 10L, null);
        } else {
            film.failed(Kind.CLIP, running.itemId(), running.tryNumber(), "run_timeout", true, false);
        }
    }

    private void captioned() {
        film.recipeVersion = 2;
        film.finished();
    }

    private FilmSituation now() {
        return FilmSituation.of(film.content(), 0L, 0L, 150L);
    }

    @Test
    void theLastClipAskedForIsInUseOnceItIsReady() {
        captioned();
        FilmTake second = running(2);
        assertThat(inUse()).as("while the new one is made").isEqualTo(1);

        ends(second, FilmTake.Status.SUCCEEDED);

        assertThat(inUse()).isEqualTo(2);
    }

    @Test
    void aClipOnItsWayDoesNotReplaceTheOnePutBackMeanwhile() {
        captioned();
        FilmTake second = running(2);
        film.choose(take(1));

        ends(second, FilmTake.Status.SUCCEEDED);

        assertThat(inUse()).isEqualTo(1);
    }

    @Test
    void aClipThatStillWaitedForItsTurnDoesNotReplaceTheOnePutBackEither() {
        captioned();
        film.wished(Kind.CLIP, film.first.id());
        film.choose(take(1));

        ends(running(2), FilmTake.Status.SUCCEEDED);

        assertThat(inUse()).isEqualTo(1);
    }

    @Test
    void aClipAskedForAfterTheChoiceComesIntoUseAndAFailedOneDoesNot() {
        captioned();
        film.shotAgain(film.first);
        film.choose(take(1));
        assertThat(inUse()).isEqualTo(1);

        FilmTake third = running(3);
        ends(third, FilmTake.Status.FAILED);
        assertThat(inUse()).isEqualTo(1);

        ends(running(4), FilmTake.Status.SUCCEEDED);
        assertThat(inUse()).isEqualTo(4);
    }

    @Test
    void ofAGivenUpClipFoundLateAndTheOneAskedForAfterItTheLaterAskedIsInUse() {
        captioned();
        film.failed(Kind.CLIP, film.first.id(), 2, "start_lost", false, false);
        ends(running(3), FilmTake.Status.SUCCEEDED);
        film.takes.removeIf(take -> take.kind() == Kind.CLIP && take.tryNumber() == 2);
        film.now = film.now.plusSeconds(3600);

        film.take(Kind.CLIP, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);

        assertThat(inUse()).isEqualTo(3);
    }

    @Test
    void aFilmWithoutAChoiceKeepsItsNewestClipAndALaterChoiceReplacesAnEarlierOne() {
        captioned();
        film.shotAgain(film.first);
        film.shotAgain(film.first);
        assertThat(inUse()).isEqualTo(3);

        film.choose(take(1));
        film.choose(take(2));

        assertThat(inUse()).isEqualTo(2);
    }

    @Test
    void anotherClipOfOneSceneLeavesTheOtherScenesTheirs() {
        captioned();
        film.shotAgain(film.first);
        FilmTake other = film.shotAgain(film.second);

        film.choose(take(1));

        assertThat(FilmSituation.toMake(film.content(), finishing(Kind.JOIN)).sources())
                .containsExactly(take(1).id(), other.id());
    }

    @Test
    void aNewClipAndAnOldOnePutBackOfferTheRebuildAndTheOneOfTheFilmOffersNothing() {
        captioned();
        film.shotAgain(film.first);
        assertThat(FilmSituation.toBuild(film.content()))
                .containsExactly(finishing(Kind.JOIN), finishing(Kind.MIX), finishing(Kind.CUT));
        assertThat(now().offers()).containsExactly(new Offer(Action.REBUILD, 150L));

        film.choose(take(1));
        assertThat(now().offers()).isEmpty();
        assertThat(FilmSituation.toBuild(film.content())).isEmpty();

        film.choose(take(2));
        assertThat(now().offers()).hasSize(1);
        film.step(Kind.JOIN);
        film.step(Kind.MIX);
        film.step(Kind.CUT);
        assertThat(now().offers()).isEmpty();
        film.choose(take(1));
        assertThat(now().offers()).as("the first clip is now the one that is not in the film").hasSize(1);
    }

    @Test
    void theNextClipOpensOnThePictureOfTheClipInUseUnlessThePressNamesAnother() {
        captioned();
        FilmTake drawnFirst = newest(new Item(Kind.PICTURE, film.first.id()));
        FilmTake drawnLater = film.take(Kind.PICTURE, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);
        FilmTake.With with = new FilmTake.With(null, null, "slowly", null, List.of(drawnFirst.id()));
        film.with(newest(clip(film.first)), with, false, null);
        assertThat(FilmSituation.toMake(film.content(), clip(film.first))).isEqualTo(with);

        film.with(newest(clip(film.first)), null, false, null);
        assertThat(FilmSituation.toMake(film.content(), clip(film.first)).sources())
                .as("a clip without a record opened on the newest picture").containsExactly(drawnLater.id());

        FilmTake.With asked = new FilmTake.With(null, null, null, null, List.of(drawnFirst.id()));
        film.with(newest(clip(film.first)), with, true, asked);
        assertThat(FilmSituation.toMake(film.content(), clip(film.first))).isEqualTo(asked);
    }

    @Test
    void aFailedClipIsRepeatedFromThePictureDrawnAgainAndNotFromItsOwnRecord() {
        film.storyboard();
        film.shootAgreed = 1000L;
        FilmTake drawnFirst = newest(new Item(Kind.PICTURE, film.first.id()));
        film.with(film.failed(Kind.CLIP, film.first.id(), 1, "run_timeout", true, false),
                new FilmTake.With(null, null, null, null, List.of(drawnFirst.id())), true, null);
        FilmTake redrawn = film.take(Kind.PICTURE, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);

        assertThat(FilmSituation.toMake(film.content(), clip(film.first)).sources()).containsExactly(redrawn.id());
    }

    @Test
    void aLineAndAClipOfAFinishedFilmStartInOnePassAndNoRebuildIsOfferedUntilBothAreMade() {
        captioned();
        film.shotAgain(film.second);
        film.wished(Kind.LINE, film.line.id());
        film.wished(Kind.CLIP, film.first.id());

        assertThat(now().next()).containsExactly(new Item(Kind.LINE, film.line.id()), clip(film.first));
        assertThat(now().status()).isEqualTo(Status.DONE);
        assertThat(now().offers()).isEmpty();
        assertThat(FilmSituation.of(film.content(), null, null, null).offers()).as("while no price is known")
                .isEmpty();

        film.readAgain(film.line);
        assertThat(now().next()).containsExactly(clip(film.first));
        FilmTake second = running(2);
        assertThat(now().move()).isEqualTo(Move.WAIT);
        assertThat(now().offers()).isEmpty();
        ends(second, FilmTake.Status.SUCCEEDED);
        assertThat(now().offers()).containsExactly(new Offer(Action.REBUILD, 150L));
    }

    @Test
    void linesStayOpenWhileAClipOfAFinishedFilmIsMade() {
        captioned();
        running(2);

        assertThat(FilmSituation.redoable(film.content(), new Item(Kind.LINE, film.line.id()), 0L, 200L)).isTrue();
    }

    @Test
    void scenesAreShotAgainAndTakesChosenOnlyWhileNoFinishingStepWaitsOrRuns() {
        assertThat(SceneTakes.begun(film.content())).as("a storyboard").isFalse();
        captioned();
        assertThat(SceneTakes.open(film.content(), 0L)).isTrue();
        assertThat(SceneTakes.choosable(film.content(), null)).as("a choice needs no price").isTrue();

        FilmTake wished = film.wished(Kind.CUT, film.id);
        assertThat(SceneTakes.open(film.content(), 0L)).isFalse();
        assertThat(SceneTakes.choosable(film.content(), 0L)).isFalse();

        film.with(wished, wished.madeWith(), false, null);
        film.take(Kind.JOIN, film.id, 2, FilmTake.Status.RUNNING, null, null);
        assertThat(SceneTakes.open(film.content(), 0L)).isFalse();
        assertThat(SceneTakes.choosable(film.content(), 0L)).isFalse();
    }

    /** Every scene shot, voice track and join made, and the mix ended with {@code code}. */
    private void stoppedAtTheMix(String code) {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(Kind.CLIP, film.first.id());
        film.done(Kind.CLIP, film.second.id());
        film.step(Kind.TRACK);
        film.step(Kind.JOIN);
        film.failed(Kind.MIX, film.id, 1, code, true, false);
    }

    @Test
    void aFilmThatStoppedAfterItsClipsIsShotAgainUnlessAStopOrThePriceHoldsIt() {
        stoppedAtTheMix("run_timeout");
        assertThat(SceneTakes.open(film.content(), 100L)).isTrue();
        assertThat(SceneTakes.open(film.content(), 5000L)).as("above the total agreed to").isFalse();
        assertThat(SceneTakes.open(film.content(), null)).isFalse();

        film.takes.clear();
        stoppedAtTheMix("insufficient_credits");
        assertThat(SceneTakes.open(film.content(), 100L)).isFalse();
    }

    @Test
    void aFilmStillBeingFinishedForTheFirstTimeTakesNoOtherClip() {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(Kind.CLIP, film.first.id());
        film.done(Kind.CLIP, film.second.id());
        assertThat(SceneTakes.choosable(film.content(), 100L)).as("the first steps are about to start").isFalse();

        film.failed(Kind.TRACK, film.id, 1, "run_timeout", true, false);
        assertThat(SceneTakes.choosable(film.content(), 100L)).as("the join is about to start").isFalse();
        film.step(Kind.JOIN);
        assertThat(SceneTakes.choosable(film.content(), 100L)).isTrue();
    }

    @Test
    void aFilmThatStoppedAtItsMixIsResumedWithTheNewClipAndPaysTheJoinAgain() {
        stoppedAtTheMix("run_timeout");
        film.wished(Kind.CLIP, film.first.id());
        assertThat(FilmSituation.of(film.content(), 0L, 300L).next()).containsExactly(clip(film.first));

        film.shotAgain(film.first);

        FilmSituation rested = FilmSituation.of(film.content(), 0L, 150L);
        assertThat(rested.next()).isEmpty();
        assertThat(rested.offers()).containsExactly(new Offer(Action.RESUME, 150L));
        assertThat(FilmSituation.shootItems(film.content()))
                .filteredOn(item -> FilmSituation.left(film.content(), item))
                .containsExactly(finishing(Kind.JOIN), finishing(Kind.MIX), finishing(Kind.CUT));
    }

    private Item picture(Film.Scene scene) {
        return new Item(Kind.PICTURE, scene.id());
    }

    /** The next clip of the first scene, shot from this picture because the press named it. */
    private FilmTake shotFrom(FilmTake picture) {
        FilmTake newest = newest(clip(film.first));
        FilmTake wished = film.with(newest, newest.madeWith(), true,
                new FilmTake.With(null, null, null, null, List.of(picture.id())));
        FilmTake.With with = FilmSituation.toMake(film.content(), clip(film.first));
        film.with(wished, newest.madeWith(), false, null);
        return film.with(film.shotAgain(film.first), with, false, null);
    }

    private List<UUID> nextOpensOn() {
        return FilmSituation.toMake(film.content(), clip(film.first)).sources();
    }

    private UUID shown() {
        return SceneTakes.shown(film.content(), film.first.id()).orElseThrow().id();
    }

    private UUID presentPreview() {
        return SceneTakes.preview(film.content(), film.first.id()).map(FilmTake::id).orElse(null);
    }

    @Test
    void aMadePreviewIsNotTheScenesPictureAndMakesNothingOutOfDate() {
        captioned();
        UUID drawn = newest(picture(film.first)).id();

        FilmTake preview = film.preview(film.first, "a red coat");

        assertThat(FilmSituation.result(film.content(), picture(film.first)).orElseThrow().id()).isEqualTo(drawn);
        assertThat(shown()).isEqualTo(drawn);
        assertThat(presentPreview()).isEqualTo(preview.id());
        assertThat(nextOpensOn()).as("no press named it").containsExactly(drawn);
        assertThat(FilmSituation.toBuild(film.content())).isEmpty();
        assertThat(now().offers()).isEmpty();
        assertThat(now().status()).isEqualTo(Status.DONE);
        assertThat(FilmSituation.toMake(film.content(), finishing(Kind.JOIN)).sources())
                .doesNotContain(preview.id());
    }

    @Test
    void aClipShotFromThePreviewKeepsItsPictureForTheNextOneAndGoingBackShowsTheEarlierPicture() {
        captioned();
        UUID drawn = newest(picture(film.first)).id();
        FilmTake preview = film.preview(film.first, "a red coat");

        FilmTake shot = shotFrom(preview);

        assertThat(shot.madeWith().sources()).containsExactly(preview.id());
        assertThat(presentPreview()).as("it was used").isNull();
        assertThat(shown()).isEqualTo(preview.id());
        assertThat(nextOpensOn()).containsExactly(preview.id());

        film.choose(take(1));
        assertThat(shown()).isEqualTo(drawn);
        assertThat(nextOpensOn()).containsExactly(drawn);
    }

    @Test
    void anotherChangeReplacesThePreviewAndNeitherAFailedOneNorAFailedClipTakesItAway() {
        captioned();
        UUID drawn = newest(picture(film.first)).id();
        film.preview(film.first, "a red coat");
        FilmTake second = film.preview(film.first, "a green coat");
        assertThat(presentPreview()).isEqualTo(second.id());

        film.with(film.failed(Kind.PICTURE, film.first.id(), 4, "image_refused", true, false),
                Films.tried("a hat"), false, null);
        assertThat(presentPreview()).isEqualTo(second.id());

        film.with(film.failed(Kind.CLIP, film.first.id(), 2, "run_timeout", true, false),
                new FilmTake.With(null, null, null, null, List.of(second.id())), false, null);
        assertThat(presentPreview()).isEqualTo(second.id());
        assertThat(nextOpensOn()).as("not on the picture of the failed try").containsExactly(drawn);
    }

    @Test
    void aPreviewIsDrawnFromThePictureInUseAndOnlyTheSheetsThatPictureNeverSaw() {
        captioned();
        UUID drawn = newest(picture(film.first)).id();
        assertThat(film.preview(film.first, "rain").madeWith().sources()).containsExactly(drawn);
        Item girl = new Item(Kind.CHARACTER, film.girl.id());
        FilmTake before = newest(girl);

        FilmTake sheet = film.with(
                film.take(Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null),
                new FilmTake.With(null, null, "a red coat"), false, null);
        assertThat(SceneTakes.unseen(film.content(), film.first.id())).containsExactly(sheet);
        assertThat(SceneTakes.played(film.content(), girl)).as("no clip shows it yet").contains(before);
        FilmTake dressed = film.preview(film.first, "a red coat");
        assertThat(dressed.madeWith().sources()).as("not from the preview nobody shot")
                .containsExactly(drawn, sheet.id());

        assertThat(SceneTakes.played(film.content(), girl)).as("only tried").contains(before);
        shotFrom(dressed);
        assertThat(SceneTakes.unseen(film.content(), film.first.id())).isEmpty();
        assertThat(SceneTakes.unseen(film.content(), film.second.id())).containsExactly(sheet);
        assertThat(SceneTakes.played(film.content(), girl)).contains(sheet);
        FilmTake again = film.preview(film.first, "a moon");
        assertThat(again.madeWith().sources()).containsExactly(dressed.id());
        shotFrom(again);
        assertThat(film.preview(film.first, "stars").madeWith().sources())
                .as("the sheet came in two pictures before").containsExactly(again.id());
    }

    @Test
    void aSceneWaitsForItsPreviewAndTheOtherScenesDoNot() {
        captioned();
        film.with(newest(picture(film.first)), null, true, Films.tried("a red coat"));

        assertThat(SceneTakes.drawing(film.content(), film.first.id())).isTrue();
        assertThat(SceneTakes.changing(film.content(), film.first.id())).isTrue();
        assertThat(SceneTakes.changing(film.content(), film.second.id())).isFalse();
        assertThat(now().next()).containsExactly(picture(film.first));

        film.with(film.take(Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null),
                Films.tried("a red coat"), false, null);
        assertThat(SceneTakes.drawing(film.content(), film.first.id())).isTrue();
        assertThat(now().status()).isEqualTo(Status.DONE);
        assertThat(now().move()).isEqualTo(Move.WAIT);
    }

    @Test
    void aChangeIsTriedOnlyInAFinishedFilmThatIsNotPutTogetherAgain() {
        film.storyboard();
        assertThat(SceneTakes.previewable(film.content(), 0L)).isFalse();
        film.takes.clear();
        captioned();
        assertThat(SceneTakes.previewable(film.content(), 0L)).isTrue();
        film.wished(Kind.CUT, film.id);
        assertThat(SceneTakes.previewable(film.content(), 0L)).isFalse();
    }

    @Test
    void theWordsOfAMemberAreInNoText() {
        FilmTake.With with = new FilmTake.With("spoken", null, "my direction", "for all", List.of(new UUID(0, 1)));

        assertThat(with.toString()).doesNotContain("spoken", "my direction", "for all");
        assertThat(Films.tried("a red coat").toString()).doesNotContain("red");
    }

    @Test
    void aFilmWithACardThatStoppedAtItsMixHasEverySceneShot() {
        film.recipeVersion = 2;
        film.storyboard();
        film.done(Kind.PICTURE, film.card(3, "Nửa đêm.").id());
        film.done(Kind.PICTURE, film.scene(5).id());
        film.shootAgreed = 1000L;
        film.content().castScenes().forEach(scene -> film.done(Kind.CLIP, scene.id()));
        film.step(Kind.TRACK);
        film.step(Kind.JOIN);
        film.failed(Kind.MIX, film.id, 1, "run_timeout", true, false);

        assertThat(SceneTakes.begun(film.content())).isTrue();
        assertThat(SceneTakes.open(film.content(), 100L)).isTrue();
    }

    @Test
    void aLookAfterTheShootIsTriedOnTheCastScenesAlone() {
        captioned();
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.done(Kind.PICTURE, card.id());
        Item yard = new Item(Kind.PLACE, film.yard.id());

        assertThat(FilmSituation.showing(film.content(), yard)).contains(picture(card));
        assertThat(SceneTakes.lookPictures(film.content(), yard))
                .containsExactly(picture(film.first), picture(film.second));

        Film.Place other = film.place("river");
        Item river = new Item(Kind.PLACE, other.id());
        assertThat(SceneTakes.lookable(film.content(), river)).as("in no scene").isTrue();
        film.card(other, 3, "Sáng hôm sau.");
        assertThat(SceneTakes.lookable(film.content(), river)).as("in a card alone").isFalse();
        assertThat(SceneTakes.lookable(film.content(), yard)).isTrue();
    }
}

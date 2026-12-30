package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.film.application.AssistantChoices.Choice;
import com.flowcortex.film.application.FilmAssistant.Kind;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** At each stage of a film the list holds what its page has a button with words for, and nothing else. */
class AssistantChoicesTest {

    private final Films film = new Films();

    private List<Choice> choices() {
        return AssistantChoices.of(ViewedFilms.of(film));
    }

    private List<String> names() {
        return choices().stream().map(Choice::name).toList();
    }

    private Choice choice(String name) {
        return choices().stream().filter(it -> it.name().equals(name)).findFirst().orElseThrow();
    }

    /** The first clip of the first scene failed, that of the second is made. */
    private void partShot() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.failed(FilmTake.Kind.CLIP, film.first.id(), 1, "run_timeout", true, false);
        film.done(FilmTake.Kind.CLIP, film.second.id());
    }

    @Test
    void aStoryboardOffersEveryLookPictureLineAndCard() {
        Film.Scene card = film.card(3, "Nửa đêm");
        film.storyboard();
        film.done(FilmTake.Kind.PICTURE, card.id());

        assertThat(names()).containsExactly("LOOK 1", "LOOK 2", "LOOK ALL", "PICTURE 1", "LINE 1", "PICTURE 2",
                "LINE 2", "PICTURE 3", "CARD 3");
        assertThat(choice("LOOK 1")).isEqualTo(new Choice("LOOK 1", Kind.LOOK, film.girl.id(), 1, 300, null));
        assertThat(choice("LOOK 2").id()).isEqualTo(film.yard.id());
        assertThat(choice("LOOK ALL")).isEqualTo(new Choice("LOOK ALL", Kind.LOOK, null, null, 300, null));
        assertThat(choice("PICTURE 2").id()).isEqualTo(film.second.id());
        assertThat(choice("LINE 2")).isEqualTo(new Choice("LINE 2", Kind.LINE, film.told.id(), 1, 240,
                "Trời tối."));
        assertThat(choice("CARD 3")).isEqualTo(new Choice("CARD 3", Kind.CARD, card.id(), null, 60, "Nửa đêm"));
    }

    @Test
    void anItemBeingMadeTakesItsPressAndThoseThatWouldMixWithItOffTheList() {
        film.storyboard();
        film.wished(FilmTake.Kind.PICTURE, film.first.id());

        assertThat(names()).containsExactly("LINE 1", "PICTURE 2", "LINE 2");
    }

    /** The view while the engine gives no price. */
    private FilmView withoutPrices() {
        AssetFiles files = mock(AssetFiles.class);
        when(files.serves("media")).thenReturn(true);
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any()))
                .thenReturn(new AssetFileLink(ViewedFilms.LINK, Films.NOW.plusSeconds(900)));
        // Without an answer of its own a mock gives 0 for a price, which is one.
        FilmPrices prices = mock(FilmPrices.class, call -> null);
        doReturn(new FilmPrices.ShootPrice(null, null)).when(prices).shoot(any(), anyBoolean());
        FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p", "voice",
                List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "a man", "male")), 3, 4, 2, 2, 20, true,
                100);
        return new FilmViews(files, prices, mock(SystemRuns.class), properties, FilmMusicTest.set(),
                mock(MediaJobs.class), "media", Clock.fixed(Films.NOW, ZoneOffset.UTC)).of(film.content());
    }

    @Test
    void withoutPricesOnlyTheWordsOfACardAreOfferedWhichCostNothing() {
        Film.Scene card = film.card(3, "Nửa đêm");
        film.storyboard();
        film.done(FilmTake.Kind.PICTURE, card.id());
        assertThat(AssistantChoices.of(withoutPrices())).extracting(Choice::name).containsExactly("CARD 3");

        film.takes.clear();
        film.done(FilmTake.Kind.PICTURE, card.id());
        film.finished();
        assertThat(withoutPrices().film()).isNotNull();
        assertThat(AssistantChoices.of(withoutPrices())).isEmpty();
    }

    @Test
    void aSheetThatFailedCanGetAnotherLookBeforeAnyPictureIsDrawn() {
        film.failed(FilmTake.Kind.CHARACTER, film.girl.id(), 1, "image_refused", true, false);
        film.failed(FilmTake.Kind.CHARACTER, film.girl.id(), 2, "image_refused", true, false);
        film.done(FilmTake.Kind.PLACE, film.yard.id());

        assertThat(names()).containsExactly("LOOK 1", "LOOK 2");
        assertThat(choice("LOOK 1").after()).isEqualTo(2);
    }

    @Test
    void aFailedSceneOfTheFirstShootIsShotAgainWithoutWords() {
        partShot();

        assertThat(names()).containsExactly("PICTURE 1", "CLIP 1", "LINE 1", "LINE 2");
        assertThat(choice("CLIP 1")).isEqualTo(new Choice("CLIP 1", Kind.CLIP, film.first.id(), 1, 0, null));
    }

    @Test
    void aFailedSceneWaitsWhileItsPictureIsDrawnAgainAlthoughTheViewHasItsPrice() {
        partShot();
        film.wished(FilmTake.Kind.PICTURE, film.first.id());

        assertThat(ViewedFilms.of(film).scenes().getFirst().clip().retryCredits()).isEqualTo(200L);
        assertThat(names()).containsExactly("LINE 1", "LINE 2");
    }

    @Test
    void aFinishedFilmOffersLooksTriesClipsAndLines() {
        film.finished();
        film.preview(film.first, "áo đỏ");
        FilmTake clip = film.clip(film.second);
        film.with(clip, new FilmTake.With(null, null, "chậm hơn"), false, null);

        assertThat(names()).containsExactly("LOOK 1", "LOOK 2", "TRY 1", "CLIP 1", "LINE 1", "TRY 2", "CLIP 2",
                "LINE 2");
        assertThat(choice("TRY 1")).isEqualTo(new Choice("TRY 1", Kind.TRY, film.first.id(), 2, 300, "áo đỏ"));
        assertThat(choice("TRY 2").inUse()).isNull();
        assertThat(choice("CLIP 2")).isEqualTo(new Choice("CLIP 2", Kind.CLIP, film.second.id(), 1, 300,
                "chậm hơn"));
    }

    @Test
    void aLookNoShotSceneShowsHasNoButtonAlthoughTheViewHasAPrice() {
        Film.Place river = film.place("Sông");
        Film.Place market = film.place("Chợ");
        Film.Scene card = film.card(river, 3, "Nửa đêm");
        film.done(FilmTake.Kind.PLACE, river.id());
        film.done(FilmTake.Kind.PLACE, market.id());
        film.done(FilmTake.Kind.PICTURE, card.id());
        film.finished();

        assertThat(ViewedFilms.of(film).places().getLast().lookCredits()).isEqualTo(9L);
        assertThat(names()).containsExactly("LOOK 1", "LOOK 2", "TRY 1", "CLIP 1", "LINE 1", "TRY 2", "CLIP 2",
                "LINE 2");
    }

    @Test
    void aFilmWithoutAnAddressHasNoButtonsForLooksAndTries() {
        film.finished();

        assertThat(AssistantChoices.of(ViewedFilms.of(film.content(), false))).extracting(Choice::name)
                .containsExactly("CLIP 1", "LINE 1", "CLIP 2", "LINE 2");
    }

    @Test
    void nothingIsOfferedWhileAFilmIsPutTogetherOrWritten() {
        film.finished();
        film.wished(FilmTake.Kind.TRACK, film.id);
        assertThat(choices()).isEmpty();

        Films writing = new Films();
        writing.scriptState = Film.ScriptState.WRITING;
        assertThat(AssistantChoices.of(ViewedFilms.of(writing))).isEmpty();
    }

    @Test
    void oneChangeOfAllScenesIsInUseOnlyWhenEveryPictureHasIt() {
        film.storyboard();
        film.takes.replaceAll(take -> take.kind() != FilmTake.Kind.PICTURE ? take
                : new FilmTake(take.id(), take.kind(), take.itemId(), take.tryNumber(), take.status(), take.runId(),
                        null, null, take.output(), null, take.credits(), take.createdAt(), take.finishedAt(), false,
                        new FilmTake.With(null, null, null, "màu ấm", null), null));
        assertThat(choice("LOOK ALL").inUse()).isEqualTo("màu ấm");

        FilmTake first = film.takes.stream().filter(take -> take.itemId().equals(film.first.id())).findFirst()
                .orElseThrow();
        film.with(first, new FilmTake.With(null, null, "trăng tròn"), false, null);
        assertThat(choice("LOOK ALL").inUse()).isNull();
        assertThat(choice("PICTURE 1").inUse()).isEqualTo("trăng tròn");
    }

    @Test
    void noWordsOfTheMemberAreInTheTextOfAChoice() {
        film.storyboard();

        assertThat(choices().toString()).contains("LINE 1").doesNotContain("Dạ.");
    }
}

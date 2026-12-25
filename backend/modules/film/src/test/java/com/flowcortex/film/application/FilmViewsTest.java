package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class FilmViewsTest {

    private final Films film = new Films();
    private final AssetFiles files = mock(AssetFiles.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final FilmViews views = new FilmViews(files, prices, Clock.fixed(Films.NOW, ZoneOffset.UTC));

    private void signs() {
        when(files.serves("media")).thenReturn(true);
        when(files.sign(anyString(), anyString(), any(), anyString(), any())).thenAnswer(call -> new AssetFileLink(
                call.getArgument(2) + "/" + call.getArgument(3), Films.NOW.plus(Duration.ofMinutes(15))));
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
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.take(FilmTake.Kind.PLACE, film.yard.id(), 1, FilmTake.Status.FAILED, 0L, null);

        FilmView view = views.of(film.content());

        assertThat(view.status()).isEqualTo(FilmSituation.Status.STORYBOARD);
        assertThat(view.failureCode()).isEqualTo("run_timeout");
        assertThat(view.characters().getFirst().picture().state()).isEqualTo(FilmSituation.ItemState.DONE);
        assertThat(view.characters().getFirst().picture().url()).isEqualTo("INLINE/Na.png");
        assertThat(view.places().getFirst().picture().failureCode()).isEqualTo("run_timeout");
        assertThat(view.scenes().getFirst().picture().state()).isEqualTo(FilmSituation.ItemState.PENDING);
        assertThat(view.seconds()).isEqualTo(11);
        assertThat(view.spentCredits()).isEqualTo(10);
        assertThat(view.offers()).containsExactly(new FilmView.Offer(FilmSituation.Action.RESUME, 0L));
        assertThat(view.film()).isNull();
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
        verify(files, times(1)).sign(anyString(), anyString(), eq(AssetFiles.Disposition.ATTACHMENT), anyString(),
                any());
    }
}

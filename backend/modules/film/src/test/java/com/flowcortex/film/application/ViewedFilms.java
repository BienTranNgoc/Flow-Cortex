package com.flowcortex.film.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;

/** The view of a film as its page gets it, with every price known: 9 for an item, 200 for a clip. */
final class ViewedFilms {

    /** Part of the address of every file; none of it may reach a model. */
    static final String LINK = "https://files.example/";

    private ViewedFilms() {
    }

    static FilmView of(Films film) {
        return of(film.content(), true);
    }

    /** {@code linked} false is a store no address can be given for. */
    static FilmView of(Film.Content content, boolean linked) {
        AssetFiles files = mock(AssetFiles.class);
        when(files.serves("media")).thenReturn(linked);
        when(files.signForDay(anyString(), anyString(), any(), anyString(), any()))
                .thenAnswer(call -> new AssetFileLink(LINK + call.getArgument(3),
                        Films.NOW.plus(Duration.ofMinutes(15))));
        FilmPrices prices = mock(FilmPrices.class);
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(0L, 0L));
        when(prices.one(any(), any(), anyBoolean())).thenReturn(9L);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p", "voice",
                List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "a man", "male")), 3, 4, 2, 2, 20, true,
                100);
        return new FilmViews(files, prices, mock(SystemRuns.class), properties, FilmMusicTest.set(),
                mock(MediaJobs.class), "media", Clock.fixed(Films.NOW, ZoneOffset.UTC)).of(content);
    }
}

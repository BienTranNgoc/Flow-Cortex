package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmNames;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.trash.api.TrashBin;
import com.flowcortex.trash.api.TrashRecord;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FilmLibraryTest {

    private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

    private final FilmService films = mock(FilmService.class);
    private final FilmStore store = mock(FilmStore.class);
    private final FilmViews views = mock(FilmViews.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final TrashBin trash = mock(TrashBin.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final FilmLibrary library = new FilmLibrary(films, store, views, prices, trash, clock);

    @Test
    void newestBuildsCardsWithFirstAvailableScenePictureAndDoneClipCount() {
        Films written = new Films().storyboard();
        written.done(FilmTake.Kind.CLIP, written.first.id());
        Film.Content writtenContent = written.content();

        Films writing = new Films();
        writing.scriptState = Film.ScriptState.WRITING;
        Film.Content writingContent = writing.content();

        when(store.readNewest(written.owner, 12)).thenReturn(List.of(writtenContent, writingContent));
        when(prices.remaining(writtenContent, false, false)).thenReturn(0L);
        when(prices.remaining(writtenContent, true, false)).thenReturn(20L);
        when(views.shown(eq(writtenContent), eq(new Item(FilmTake.Kind.PICTURE, written.first.id())), eq("scene-1")))
                .thenReturn(null);
        when(views.shown(eq(writtenContent), eq(new Item(FilmTake.Kind.PICTURE, written.second.id())), eq("scene-2")))
                .thenReturn("https://cdn.example/scene-2.png");

        List<FilmLibrary.Card> cards = library.newest(written.owner, 12);

        verify(films).requireEnabled();
        assertThat(cards).hasSize(2);
        assertThat(cards.get(0)).isEqualTo(new FilmLibrary.Card(
                written.id, "Đèn", FilmSituation.Status.STORYBOARD, "https://cdn.example/scene-2.png", 1, 2));
        assertThat(cards.get(1).id()).isEqualTo(writing.id);
        assertThat(cards.get(1).pictureUrl()).isNull();
        assertThat(cards.get(1).clipsDone()).isZero();
    }

    @Test
    void renameValidatesTitleAndPropagatesNotFound() {
        UUID owner = UUID.randomUUID();
        UUID filmId = UUID.randomUUID();

        assertThatThrownBy(() -> library.rename(owner, filmId, null))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> library.rename(owner, filmId, "   "))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> library.rename(owner, filmId, "a".repeat(FilmNames.MAX + 1)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> library.rename(owner, filmId, "Line 1\nLine 2"))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> library.rename(owner, filmId, "Line\u2028Break"))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> library.rename(owner, filmId, "Para\u2029Break"))
                .isInstanceOf(UnprocessableEntityException.class);

        when(store.rename(owner, filmId, "Tên mới")).thenReturn(false);
        assertThatThrownBy(() -> library.rename(owner, filmId, "  Tên mới  "))
                .isInstanceOf(NotFoundException.class);

        when(store.rename(owner, filmId, "Tên hợp lệ")).thenReturn(true);
        library.rename(owner, filmId, "  Tên hợp lệ  ");
        verify(store).rename(owner, filmId, "Tên hợp lệ");
    }

    @Test
    void deleteRecordsTrashEntryAndNormalizesBlankTitle() {
        UUID owner = UUID.randomUUID();
        UUID filmId = UUID.randomUUID();

        when(store.trash(owner, filmId, NOW)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> library.delete(owner, filmId))
                .isInstanceOf(NotFoundException.class);

        when(store.trash(owner, filmId, NOW)).thenReturn(Optional.of("Phim của tôi"));
        library.delete(owner, filmId);

        ArgumentCaptor<TrashRecord> record = ArgumentCaptor.forClass(TrashRecord.class);
        verify(trash).record(record.capture());
        assertThat(record.getValue().type()).isEqualTo(FilmTrashProvider.TYPE);
        assertThat(record.getValue().itemId()).isEqualTo(filmId.toString());
        assertThat(record.getValue().name()).isEqualTo("Phim của tôi");

        UUID untitledId = UUID.randomUUID();
        when(store.trash(owner, untitledId, NOW)).thenReturn(Optional.of("   "));
        library.delete(owner, untitledId);
        verify(trash).record(new TrashRecord(
                FilmTrashProvider.TYPE, untitledId.toString(), owner, owner, null, "trash.location.films"));
        verify(films, org.mockito.Mockito.atLeastOnce()).requireEnabled();
        verify(store, org.mockito.Mockito.atLeastOnce()).trash(eq(owner), any(), eq(NOW));
    }
}

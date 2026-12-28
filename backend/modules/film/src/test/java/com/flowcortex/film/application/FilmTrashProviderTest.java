package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FilmTrashProviderTest {

    private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

    private final FilmStore store = mock(FilmStore.class);
    private final FilmReferences references = mock(FilmReferences.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final FilmTrashProvider provider = new FilmTrashProvider(store, references, clock);

    @Test
    void metadataAndRestoreOutcomesMatchStoreResult() {
        assertThat(provider.type()).isEqualTo("film");
        assertThat(provider.purgeRank()).isEqualTo(40);
        assertThat(provider.remindsBeforeExpiry()).isTrue();

        UUID owner = UUID.randomUUID();
        UUID filmId = UUID.randomUUID();

        assertThat(provider.restore(new TrashItemRef("film", "not-a-uuid", owner)))
                .isInstanceOf(RestoreOutcome.Gone.class);

        when(store.restore(owner, filmId, NOW)).thenReturn(false);
        assertThat(provider.restore(new TrashItemRef("film", filmId.toString(), owner)))
                .isInstanceOf(RestoreOutcome.Gone.class);

        when(store.restore(owner, filmId, NOW)).thenReturn(true);
        assertThat(provider.restore(new TrashItemRef("film", filmId.toString(), owner)))
                .isInstanceOf(RestoreOutcome.Restored.class);
    }

    @Test
    void purgeHandlesMalformedIdAndAllStoreOutcomes() {
        UUID owner = UUID.randomUUID();
        UUID filmId = UUID.randomUUID();

        assertThat(provider.purge(new TrashItemRef("film", "bad-id", owner)))
                .isInstanceOf(PurgeOutcome.Gone.class);
        verify(references, never()).releaseOncePurged(filmId);

        when(store.purge(owner, filmId)).thenReturn(FilmStore.Purge.PURGED);
        assertThat(provider.purge(new TrashItemRef("film", filmId.toString(), owner)))
                .isInstanceOf(PurgeOutcome.Purged.class);
        verify(references).releaseOncePurged(filmId);

        when(store.purge(owner, filmId)).thenReturn(FilmStore.Purge.GONE);
        assertThat(provider.purge(new TrashItemRef("film", filmId.toString(), owner)))
                .isInstanceOf(PurgeOutcome.Gone.class);

        when(store.purge(owner, filmId)).thenReturn(FilmStore.Purge.UNSETTLED);
        assertThat(provider.purge(new TrashItemRef("film", filmId.toString(), owner)))
                .isEqualTo(new PurgeOutcome.Blocked(FilmTrashProvider.UNSETTLED));
    }
}


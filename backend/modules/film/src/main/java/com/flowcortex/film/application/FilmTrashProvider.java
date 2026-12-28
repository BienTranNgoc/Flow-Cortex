package com.flowcortex.film.application;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Trash side of films. Restore clears the deletion and nothing else, so nothing starts by itself. Purge deletes the
 * film with its script and tries; the credit ledger, the run history, the finished film in the Library and the made
 * files stay.
 */
@Component
class FilmTrashProvider implements TrashProvider {

    static final String TYPE = "film";
    static final String UNSETTLED = "film.trash.running";

    private static final Logger LOG = LoggerFactory.getLogger(FilmTrashProvider.class);
    private static final int PURGE_RANK = 40;

    private final FilmStore store;
    private final FilmReferences references;
    private final Clock clock;

    FilmTrashProvider(FilmStore store, FilmReferences references, Clock clock) {
        this.store = store;
        this.references = references;
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public int purgeRank() {
        return PURGE_RANK;
    }

    @Override
    public boolean remindsBeforeExpiry() {
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public RestoreOutcome restore(TrashItemRef item) {
        UUID id = filmId(item);
        if (id == null || !store.restore(item.ownerId(), id, clock.instant())) {
            return new RestoreOutcome.Gone();
        }
        LOG.info("film.trash outcome=restored filmId={}", id);
        return new RestoreOutcome.Restored();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PurgeOutcome purge(TrashItemRef item) {
        UUID id = filmId(item);
        if (id == null) {
            return new PurgeOutcome.Gone();
        }
        // Before the rows go; files of a film that stays after all are not given up.
        references.releaseOncePurged(id);
        FilmStore.Purge outcome = store.purge(item.ownerId(), id);
        LOG.info("film.trash outcome=purge filmId={} result={}", id, outcome);
        return switch (outcome) {
            case PURGED -> new PurgeOutcome.Purged();
            case GONE -> new PurgeOutcome.Gone();
            case UNSETTLED -> new PurgeOutcome.Blocked(UNSETTLED);
        };
    }

    private static UUID filmId(TrashItemRef item) {
        try {
            return UUID.fromString(item.itemId());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}

package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.entity.domain.BundleChanges.Change;
import com.flowcortex.entity.domain.VersionCheck.Verdict;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Whether an edit's base version may write against the current one. */
class VersionCheckTest {

    private static final List<Change> RENAMED = List.of(Change.of("renamed"));

    @Test
    void theCurrentVersionIsAccepted() {
        assertThat(VersionCheck.accepts(3, 3, RENAMED)).isEqualTo(Verdict.ACCEPTED);
    }

    @Test
    void theVersionBeforeAConversionIsAccepted() {
        assertThat(VersionCheck.accepts(3, 4, List.of(Change.migrated()))).isEqualTo(Verdict.ACCEPTED);
    }

    @Test
    void theVersionBeforeAnyOtherChangeIsStale() {
        assertThat(VersionCheck.accepts(3, 4, RENAMED)).isEqualTo(Verdict.STALE);
        assertThat(VersionCheck.accepts(3, 4, List.of(Change.migrated(), Change.of("renamed")))).isEqualTo(Verdict.STALE);
        assertThat(VersionCheck.accepts(3, 4, List.of())).isEqualTo(Verdict.STALE);
    }

    @Test
    void twoVersionsBeforeIsStaleEvenAfterAConversion() {
        assertThat(VersionCheck.accepts(2, 4, List.of(Change.migrated()))).isEqualTo(Verdict.STALE);
    }

    @Test
    void aVersionAheadOfTheCurrentOneIsStale() {
        assertThat(VersionCheck.accepts(5, 4, List.of(Change.migrated()))).isEqualTo(Verdict.STALE);
    }

    @Test
    void noBaseVersionIsMissing() {
        assertThat(VersionCheck.accepts(null, 3, RENAMED)).isEqualTo(Verdict.MISSING);
    }
}

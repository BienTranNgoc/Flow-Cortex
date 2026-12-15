package com.flowcortex.entity.domain;

import com.flowcortex.entity.domain.BundleChanges.Change;
import java.util.List;

/** Whether an edit's base version may write against the entity's current version. */
public final class VersionCheck {

    public enum Verdict {
        ACCEPTED,
        /** No base version was sent. */
        MISSING,
        /** The base version is not the one the entity is at. */
        STALE
    }

    private VersionCheck() {
    }

    /**
     * The current version is accepted, and so is the one just before it when the current version's only change is
     * {@code migrated}: a conversion changes nothing a member saw, so an editor opened before it is not stale.
     */
    public static Verdict accepts(Integer base, int current, List<Change> currentChanges) {
        if (base == null) {
            return Verdict.MISSING;
        }
        if (base == current) {
            return Verdict.ACCEPTED;
        }
        boolean convertedOnly = currentChanges.size() == 1 && BundleChanges.MIGRATED.equals(currentChanges.get(0).code());
        return base == current - 1 && convertedOnly ? Verdict.ACCEPTED : Verdict.STALE;
    }
}

package com.flowcortex.user.api;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Asks which owners may have work started for them while nobody is present, such as a scheduled run. An owner
 * who is suspended, who has asked for the account to be deleted (pending, expired or finalizing) or who has no
 * account row any more is not allowed.
 */
public interface BackgroundWorkGate {

    /**
     * The subset of {@code ownerIds} for whom background work may start. Never throws for an unknown id: it is
     * simply absent from the answer. An empty input answers empty without a query.
     */
    Set<UUID> allowed(Collection<UUID> ownerIds);
}

package com.flowcortex.user.api;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Cross-module lookup port: resolves a user id (typically an already-authenticated JWT subject)
 * into a {@link CurrentUser} view. Deliberately not owner-scoped — identity was already
 * established by a verified signature, unlike {@code UserService}'s owner-scoped CRUD.
 *
 * <p>The handle {@code :modules:workflow} uses for "who is the current caller" without depending
 * on this module's JPA entity or repository.
 *
 * <p>Also the per-request suspension gate: a SUSPENDED row throws {@link
 * org.springframework.security.access.AccessDeniedException} (403) instead of resolving.
 */
public interface UserDirectory {

    Optional<CurrentUser> findById(UUID id);

    /** The id of the account with exactly this email, ignoring case, SUSPENDED ones included. For admin routes. */
    Optional<UUID> findIdByEmail(String email);

    /**
     * The email of each id that still has a row, SUSPENDED ones included, in one lookup; an id with
     * no row is absent from the map. Not the suspension gate {@link #findById} is.
     */
    Map<UUID, String> findEmailsByIds(Collection<UUID> ids);

    /** {@link #findEmailsByIds} masked as the users list masks them, for a reader without the identity key. */
    Map<UUID, String> findMaskedEmailsByIds(Collection<UUID> ids);

    /**
     * The name other people may read for each id that still has a row, SUSPENDED ones included, in one
     * lookup; an id with no row is absent from the map. Never exposes an email or its local part: the
     * username stands in for such a name, and without one a neutral word in the request's language.
     */
    Map<UUID, String> findNamesByIds(Collection<UUID> ids);

    /**
     * The name stored on each account, which may be part of its email: only for staff screens that may
     * show the email too. Otherwise as {@link #findNamesByIds}.
     */
    Map<UUID, String> findStoredNamesByIds(Collection<UUID> ids);

    /**
     * The email of an active account whose owner has confirmed it; empty for an unconfirmed, suspended or unknown
     * account. It is the only address content a member produced may be mailed to.
     */
    Optional<String> findConfirmedEmail(UUID id);
}

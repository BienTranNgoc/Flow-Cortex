package com.flowcortex.profile.api;

import java.io.InputStream;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Current avatars of any member. Nothing here checks who is asking: the calling module decides that first. The bytes
 * are handed over instead of a signed link because the object key names the member's internal id.
 */
public interface ProfileAvatars {

    /** A hardened image; the caller closes {@code content}. */
    record Avatar(String contentType, long bytes, InputStream content) {
    }

    /** The ids among {@code userIds} that have an avatar. */
    Set<UUID> present(Collection<UUID> userIds);

    /** Empty when the member has no avatar, or when the store does not answer. */
    Optional<Avatar> open(UUID userId);
}

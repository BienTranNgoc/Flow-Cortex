package com.flowcortex.community.application;

import java.time.Instant;
import java.util.UUID;

/**
 * Position of the last row of a page ordered by time, then id. {@code id} is the id of the listed row (a follow, a
 * block, a published workflow, a post, a reply), never of a member.
 */
public record PageCursor(Instant at, UUID id) implements Cursor {

    static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    @Override
    public String encode() {
        return Cursor.pack(at, id);
    }

    /**
     * @param value as received; null reads the first page
     * @throws com.flowcortex.shared.web.LocalizedStatusException 400 when it is not a cursor {@link #encode} produced
     */
    public static PageCursor decode(String value) {
        return Cursor.unpack(value, 2, parts -> new PageCursor(Cursor.instant(parts[0]), UUID.fromString(parts[1])));
    }
}

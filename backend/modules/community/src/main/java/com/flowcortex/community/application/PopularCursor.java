package com.flowcortex.community.application;

import java.time.Instant;
import java.util.UUID;

/**
 * Position in the popular order. Every page of one reading counts the likes and posts up to {@code asOf}, the moment
 * its first page was read, so what arrives later moves nothing between pages.
 */
record PopularCursor(Instant asOf, long likes, Instant at, UUID id) implements Cursor {

    @Override
    public String encode() {
        return Cursor.pack(asOf, likes, at, id);
    }

    static PopularCursor decode(String value) {
        return Cursor.unpack(value, 4, parts -> new PopularCursor(Cursor.instant(parts[0]), Long.parseLong(parts[1]),
                Cursor.instant(parts[2]), UUID.fromString(parts[3])));
    }
}

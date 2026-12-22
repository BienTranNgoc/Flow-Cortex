package com.flowcortex.community.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Position of the last row of a page in the order time descending, then id descending. {@code id} is the id of the
 * listed row (a follow, a block, a published workflow), never of a member.
 */
public record PageCursor(Instant at, UUID id) {

    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    /** Opaque, URL-safe form handed to the client. */
    public String encode() {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, at);
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((micros + ":" + id).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param value as received; null reads the first page
     * @throws LocalizedStatusException 400 when it is not a cursor {@link #encode} produced
     */
    public static PageCursor decode(String value) {
        if (value == null) {
            return null;
        }
        try {
            String text = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            int separator = text.indexOf(':');
            Instant at = Instant.EPOCH.plus(Long.parseLong(text.substring(0, separator)), ChronoUnit.MICROS);
            if (at.isBefore(Instant.EPOCH) || at.isAfter(LATEST)) {
                throw new IllegalArgumentException("cursor instant is out of range");
            }
            return new PageCursor(at, UUID.fromString(text.substring(separator + 1)));
        } catch (IllegalArgumentException | IndexOutOfBoundsException | DateTimeException | ArithmeticException e) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST, new LocalizedMessage("community.cursor.invalid"));
        }
    }
}

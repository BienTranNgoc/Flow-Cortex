package com.flowcortex.community.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;

/** Where the next page of a list starts. */
interface Cursor {

    /** Opaque, URL-safe form handed to the client. */
    String encode();

    static String pack(Object... parts) {
        String text = Stream.of(parts).map(part -> part instanceof Instant at
                ? Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, at)) : part.toString())
                .collect(Collectors.joining(":"));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param value as received; null reads the first page
     * @throws LocalizedStatusException 400 when it is not a cursor of {@code parts} parts {@link #pack} produced
     */
    static <C extends Cursor> C unpack(String value, int parts, Function<String[], C> reader) {
        if (value == null) {
            return null;
        }
        try {
            String[] read = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8).split(":", -1);
            if (read.length != parts) {
                throw new IllegalArgumentException("cursor has the wrong number of parts");
            }
            return reader.apply(read);
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException e) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST, new LocalizedMessage("community.cursor.invalid"));
        }
    }

    static Instant instant(String micros) {
        Instant at = Instant.EPOCH.plus(Long.parseLong(micros), ChronoUnit.MICROS);
        if (at.isBefore(Instant.EPOCH) || at.isAfter(PageCursor.LATEST)) {
            throw new IllegalArgumentException("cursor instant is out of range");
        }
        return at;
    }
}

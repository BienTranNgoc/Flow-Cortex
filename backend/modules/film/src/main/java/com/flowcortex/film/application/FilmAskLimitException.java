package com.flowcortex.film.application;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;

/** A member asked the film assistant more often than one of the limits allows; no model was asked. */
public class FilmAskLimitException extends RuntimeException {

    private final transient LocalizedMessage detail;
    private final String code;
    private final int limit;
    private final Instant reopensAt;

    private FilmAskLimitException(LocalizedMessage detail, String code, int limit, Instant reopensAt) {
        super(code);
        this.detail = detail;
        this.code = code;
        this.limit = limit;
        this.reopensAt = reopensAt;
    }

    static FilmAskLimitException perMinute(int limit, Instant reopensAt) {
        return new FilmAskLimitException(new LocalizedMessage("film.asks.perMinute", limit), "FILM_ASKS_PER_MINUTE",
                limit, reopensAt);
    }

    static FilmAskLimitException perDay(int limit, Instant reopensAt) {
        return new FilmAskLimitException(new LocalizedMessage("film.asks.perDay", limit), "FILM_ASKS_PER_DAY", limit,
                reopensAt);
    }

    public LocalizedMessage detail() {
        return detail;
    }

    public String code() {
        return code;
    }

    public int limit() {
        return limit;
    }

    /** When the next question is taken. */
    public Instant reopensAt() {
        return reopensAt;
    }
}

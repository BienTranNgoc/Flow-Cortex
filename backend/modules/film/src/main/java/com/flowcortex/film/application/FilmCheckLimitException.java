package com.flowcortex.film.application;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;

/** A member asked for more clips to be checked than the day's limit leaves; none was. */
public class FilmCheckLimitException extends RuntimeException {

    public static final String CODE = "FILM_CHECKS_PER_DAY";

    private final transient LocalizedMessage detail;
    private final int limit;
    private final Instant reopensAt;

    FilmCheckLimitException(int limit, Instant reopensAt) {
        super(CODE);
        this.detail = new LocalizedMessage("film.checks.perDay", limit);
        this.limit = limit;
        this.reopensAt = reopensAt;
    }

    public LocalizedMessage detail() {
        return detail;
    }

    public int limit() {
        return limit;
    }

    /** When the day's count starts again. */
    public Instant reopensAt() {
        return reopensAt;
    }
}

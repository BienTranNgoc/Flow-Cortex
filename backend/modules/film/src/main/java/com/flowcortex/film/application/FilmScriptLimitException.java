package com.flowcortex.film.application;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;

/** A member asked for more scripts than one of the limits allows. */
public class FilmScriptLimitException extends RuntimeException {

    private final transient LocalizedMessage detail;
    private final String code;
    private final int limit;
    private final Instant reopensAt;

    private FilmScriptLimitException(LocalizedMessage detail, String code, int limit, Instant reopensAt) {
        super(detail.toString());
        this.detail = detail;
        this.code = code;
        this.limit = limit;
        this.reopensAt = reopensAt;
    }

    static FilmScriptLimitException atOnce(int limit) {
        return new FilmScriptLimitException(new LocalizedMessage("film.scripts.atOnce", limit),
                "FILM_SCRIPTS_AT_ONCE", limit, null);
    }

    static FilmScriptLimitException perDay(int limit, Instant reopensAt) {
        return new FilmScriptLimitException(new LocalizedMessage("film.scripts.perDay", limit),
                "FILM_SCRIPTS_PER_DAY", limit, reopensAt);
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

    /** When the day's count starts again; {@code null} for the limit on scripts written at once. */
    public Instant reopensAt() {
        return reopensAt;
    }
}

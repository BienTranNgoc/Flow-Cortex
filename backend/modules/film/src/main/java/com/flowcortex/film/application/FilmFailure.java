package com.flowcortex.film.application;

/** Why a script was not written, as the code stored on the film. */
public enum FilmFailure {
    SCRIPT_REJECTED("script_rejected"),
    STORY_REFUSED("story_refused"),
    /** No answer for now, a used-up quota included: trying again later can work. */
    WRITER_BUSY("writer_busy"),
    WRITER_UNAVAILABLE("writer_unavailable"),
    /** A picture the member gave was lost before the film could keep it. */
    PICTURES_GONE("pictures_gone");

    private final String code;

    FilmFailure(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}

package com.flowcortex.film.application;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;

/** A press agreed to a price that is not the price of now, which it carries so that the page can show it. */
public class FilmPriceChangedException extends ConflictException {

    private final Long credits;

    FilmPriceChangedException(Long credits) {
        super(new LocalizedMessage("film.price.changed"), "FILM_PRICE_CHANGED");
        this.credits = credits;
    }

    /** The price now, or {@code null} when it is not known. */
    public Long credits() {
        return credits;
    }
}

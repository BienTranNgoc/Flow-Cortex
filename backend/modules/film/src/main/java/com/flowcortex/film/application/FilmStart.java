package com.flowcortex.film.application;

/**
 * A press of start as it arrived. Everything but {@code requestKey} and {@code story} may be {@code null}.
 *
 * @param requestKey     the same key from the same owner gives the same film
 * @param ceilingCredits the highest storyboard price the member agreed to, or {@code null} when none was known
 */
public record FilmStart(String requestKey, String story, String note, String style, String frame,
        Integer wishedSecondsMin, Integer wishedSecondsMax, Long ceilingCredits) {
}

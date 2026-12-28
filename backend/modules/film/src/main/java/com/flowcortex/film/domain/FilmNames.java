package com.flowcortex.film.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** The names a film named after its script may take. */
public final class FilmNames {

    /** In characters, as the database counts them. */
    public static final int MAX = ScriptRules.MAX_TITLE;
    private static final int LAST_ENDING = 9;

    private FilmNames() {
    }

    /** The title, then the title with " (2)" to " (9)", each cut so that it stays within {@link #MAX}. */
    public static List<String> candidates(String title) {
        List<String> names = new ArrayList<>();
        names.add(title);
        IntStream.rangeClosed(2, LAST_ENDING).forEach(number -> {
            String ending = " (" + number + ")";
            int most = MAX - ending.length();
            String base = title.codePointCount(0, title.length()) <= most ? title
                    : title.substring(0, title.offsetByCodePoints(0, most)).strip();
            names.add(base + ending);
        });
        return List.copyOf(names);
    }
}

package com.flowcortex.film.domain;

import java.util.Arrays;
import java.util.Optional;

/** A drawing style of a film; its text leads the description of every sheet, place and scene picture. */
public enum FilmStyle {

    THREE_D("3d", "3D animated film still with soft rounded shapes, detailed textures, warm cinematic light and rich "
            + "colour");

    private final String key;
    private final String drawing;

    FilmStyle(String key, String drawing) {
        this.key = key;
        this.drawing = drawing;
    }

    public String key() {
        return key;
    }

    public String drawing() {
        return drawing;
    }

    public static Optional<FilmStyle> of(String key) {
        return Arrays.stream(values()).filter(style -> style.key.equals(key)).findFirst();
    }
}

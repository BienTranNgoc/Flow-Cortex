package com.flowcortex.film.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * A drawing style of a film; its text leads the description of every sheet, place and scene picture, and its name is
 * what the writer of the script is told.
 */
public enum FilmStyle {

    THREE_D("3d", "3D animation", "3D animated film still with soft rounded shapes, detailed textures, warm cinematic "
            + "light and rich colour"),
    TWO_D("2d", "2D illustration", "2D illustrated film still with clean outlines, flat colour with soft shading, "
            + "painted backgrounds and gentle light"),
    FOLK("folk", "Vietnamese folk print", "Picture in the manner of a Vietnamese folk woodblock print, with bold black "
            + "outlines, flat natural colours of vermilion, indigo, leaf green and ochre, and the grain of handmade "
            + "paper"),
    LIVE("live", "live action", "Photorealistic live-action film still with natural light, true skin and fabric "
            + "textures and a shallow depth of field");

    private final String key;
    private final String label;
    private final String drawing;

    FilmStyle(String key, String label, String drawing) {
        this.key = key;
        this.label = label;
        this.drawing = drawing;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public String drawing() {
        return drawing;
    }

    public static Optional<FilmStyle> of(String key) {
        return Arrays.stream(values()).filter(style -> style.key.equals(key)).findFirst();
    }
}

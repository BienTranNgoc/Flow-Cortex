package com.flowcortex.film.domain;

import java.util.Arrays;
import java.util.Optional;

/** The shape of a film: of its places, scene pictures, clips and finished file. Sheets are not shaped by it. */
public enum FilmFrame {

    LANDSCAPE("16:9", 1344, 768, 7),
    /** Narrower, so a caption holds fewer words. */
    PORTRAIT("9:16", 768, 1344, 5);

    private final String key;
    private final int clipWidth;
    private final int clipHeight;
    private final int captionWords;

    FilmFrame(String key, int clipWidth, int clipHeight, int captionWords) {
        this.key = key;
        this.clipWidth = clipWidth;
        this.clipHeight = clipHeight;
        this.captionWords = captionWords;
    }

    public String key() {
        return key;
    }

    /** Width over height of a clip at 720p. */
    public double clipRatio() {
        return (double) clipWidth / clipHeight;
    }

    /** The most words a caption holds. */
    public int captionWords() {
        return captionWords;
    }

    public static Optional<FilmFrame> of(String key) {
        return Arrays.stream(values()).filter(frame -> frame.key.equals(key)).findFirst();
    }
}

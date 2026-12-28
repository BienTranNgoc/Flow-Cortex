package com.flowcortex.film.domain;

import java.util.List;
import java.util.regex.Pattern;

/** The numbers of a script. The writer's schema, both instructions and the answer check read them from here. */
public final class ScriptRules {

    /** The recipe of a film started now. */
    public static final int RECIPE_VERSION = 2;
    /** From this recipe on a film is finished in four steps and has captions. */
    static final int CAPTIONED_RECIPE_VERSION = 2;

    public static final int MAX_CHARACTERS = 6;
    public static final int MAX_PLACES = 8;
    public static final int MIN_SCENES = 4;
    public static final int MAX_SCENES = 21;
    public static final int MAX_LINES = 40;
    public static final int MIN_SCENE_SECONDS = 4;
    public static final int MAX_SCENE_SECONDS = 8;

    /** A card is a scene with a text and without people; with a line it lasts as long as a cast scene. */
    public static final int MAX_CARDS = 3;
    public static final int MIN_CARD_SECONDS = 3;
    public static final int MAX_CARD_TEXT = 60;
    /**
     * What the text of a card may hold: printable ASCII without the signs the film leaves out, the Vietnamese letters
     * and a few signs. The font of the cards has them all and the worker knows how wide each is, so 60 of them always
     * fit; the join fails on a text that does not, or on a character the font lacks.
     */
    static final Pattern CARD_CHARACTERS =
            Pattern.compile("[ -\\[\\]-z|~À-ÃÈ-ÊÌÍÒ-ÕÙÚÝà-ãè-êìíò-õùúýĂăĐđĨĩŨũƠơƯưẠ-ỹ“”‘’–—…°]*");

    public static final int MAX_KEY = 40;
    public static final int MAX_SUMMARY = 160;
    public static final int MAX_LINE = 240;
    public static final int MAX_MANNER = 40;
    public static final int MAX_TITLE = 120;
    public static final int MAX_NAME = 80;
    public static final int MAX_DESCRIPTION = 800;
    public static final int MAX_LEFT_OUT = 10;
    /** Of a change asked of a picture and of the direction of a clip. */
    public static final int MAX_NOTE = 300;

    /** The most syllables of one line in a scene of 4, 5, 6, 7 and 8 seconds; one fewer for each further line. */
    public static final List<Integer> SYLLABLES = List.of(8, 10, 12, 15, 17);

    public static final int USUAL_MIN_FILM_SECONDS = 60;
    public static final int USUAL_MAX_FILM_SECONDS = 150;
    public static final int LOWEST_WISHED_SECONDS = 15;
    public static final int HIGHEST_WISHED_SECONDS = 170;

    public static final List<String> TIMES = List.of("morning", "noon", "afternoon", "sunset", "night");

    /** The feelings the film's music can have. */
    public static final List<String> MOODS = List.of("cheerful", "warm", "calm", "suspense", "sad", "adventure");
    /** The mood of a script that names none of {@link #MOODS}. */
    public static final String CALM = "calm";

    /** The speaker who is heard and never seen. */
    public static final String NARRATOR = "narrator";

    private ScriptRules() {
    }
}

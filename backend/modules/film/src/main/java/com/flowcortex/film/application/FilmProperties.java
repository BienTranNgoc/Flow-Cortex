package com.flowcortex.film.application;

import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.llm.api.image.ImageModelFacts;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flowcortex.film}: the switch, the models a new film is started with, the voice list and the limits. While
 * the switch is on, a picture model that cannot take the sheets of a full cast plus the place and the picture of a
 * shot scene stops the startup.
 *
 * @param clipsAtOnce   clips of all films that may be made at the same time; a film above it waits
 * @param picturesAtOnce as {@code clipsAtOnce}, for sheets, places and scene pictures
 * @param finishingAtOnce as {@code clipsAtOnce}, for joins, mixes and finished cuts, which share the render worker
 * @param scriptsAtOnce the configured value of the setting {@code film.script.at_once}
 * @param scriptsPerDay the configured value of the setting {@code film.script.per_day}
 * @param hearLines     whether the sound of each new line is heard by the speech recogniser and compared with its words
 * @param checksPerDay  the configured value of the setting {@code film.check.per_day}
 */
@ConfigurationProperties("flowcortex.film")
public record FilmProperties(boolean enabled, String imageModel, String videoProfile, String videoResolution,
        String speechProfile, List<Voice> voices, @DefaultValue("3") int clipsAtOnce,
        @DefaultValue("4") int picturesAtOnce, @DefaultValue("2") int finishingAtOnce,
        @DefaultValue("2") int scriptsAtOnce, @DefaultValue("20") int scriptsPerDay,
        @DefaultValue("true") boolean hearLines, @DefaultValue("100") int checksPerDay) {

    /** The sheets of a full cast, the place and, for a change tried on a shot scene, the scene's picture. */
    static final int REFERENCE_PICTURES = ScriptRules.MAX_CHARACTERS + 2;

    public FilmProperties {
        voices = voices == null ? List.of() : Voice.usable(voices);
        if (clipsAtOnce < 1) {
            throw new IllegalArgumentException("flowcortex.film.clips-at-once must be at least 1");
        }
        if (picturesAtOnce < 1) {
            throw new IllegalArgumentException("flowcortex.film.pictures-at-once must be at least 1");
        }
        if (finishingAtOnce < 1) {
            throw new IllegalArgumentException("flowcortex.film.finishing-at-once must be at least 1");
        }
        if (enabled && ImageModelFacts.forModel(imageModel)
                .filter(facts -> facts.maxReferenceImages() >= REFERENCE_PICTURES).isEmpty()) {
            throw new IllegalArgumentException("flowcortex.film.image-model must take " + REFERENCE_PICTURES
                    + " reference pictures, which " + imageModel + " does not");
        }
    }
}

package com.flowcortex.film.application;

import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.llm.api.image.ImageModelFacts;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code flowcortex.film}: the switch, the models a new film is started with and the voice list. While the switch is
 * on, a picture model that cannot take the sheets of a full cast plus the place stops the startup.
 */
@ConfigurationProperties("flowcortex.film")
public record FilmProperties(boolean enabled, String imageModel, String videoProfile, String videoResolution,
        String speechProfile, List<Voice> voices) {

    private static final int REFERENCE_PICTURES = ScriptRules.MAX_CHARACTERS + 1;

    public FilmProperties {
        voices = voices == null ? List.of() : Voice.usable(voices);
        if (enabled && ImageModelFacts.forModel(imageModel)
                .filter(facts -> facts.maxReferenceImages() >= REFERENCE_PICTURES).isEmpty()) {
            throw new IllegalArgumentException("flowcortex.film.image-model must take " + REFERENCE_PICTURES
                    + " reference pictures, which " + imageModel + " does not");
        }
    }
}

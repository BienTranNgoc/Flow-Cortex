package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.settings.api.SettingDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

class FilmCheckSettingsTest {

    @Test
    void theDaysLimitIsNeverBelowTheScenesOfOneFilm() {
        SettingDefinition<Integer> perDay = new FilmCheckSettings().filmChecksPerDaySetting(new FilmProperties(true,
                "nano-banana-2-lite", "clip", "720p", "voice", List.of(), 3, 4, 2, 2, 20, true, 100));

        assertThat(perDay.name()).isEqualTo("film.check.per_day");
        assertThat(perDay.min()).isEqualTo(ScriptRules.MAX_SCENES);
        assertThat(perDay.configuredValue()).isEqualTo(100);
    }
}

package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class FilmAskSettingsTest {

    @Test
    void aMemberMayAskTwentyTimesAMinuteAndAHundredTimesADayUntilAnAdministratorSaysOtherwise() {
        SettingDefinition<Integer> perDay = new FilmAskSettings().filmAsksPerDaySetting();

        assertThat(perDay.name()).isEqualTo("film.assistant.per_day");
        assertThat(perDay.min()).isEqualTo(1);
        assertThat(perDay.configuredValue()).isEqualTo(100);
        assertThat(new FilmAskSettings().filmAssistantMemberLimit())
                .isEqualTo(new RateLimitDefinition("film-assistant-member", 20, Duration.ofMinutes(1)));
    }
}

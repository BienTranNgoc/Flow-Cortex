package com.flowcortex.film.application;

import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingKey;
import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares how often a member may ask the film assistant: in a minute, on every server together, and on one day, in
 * Vietnam, counted as {@link FilmCheckSettings#day}. A question costs the member nothing but calls a paid model, so an
 * administrator can change the day's limit without a restart.
 */
@Configuration(proxyBeanMethods = false)
public class FilmAskSettings {

    static final SettingKey<Integer> PER_DAY = SettingKey.integerKey("film.assistant.per_day");
    static final int PER_DAY_AT_START = 100;
    static final String MINUTE = "film-assistant-member";
    static final int PER_MINUTE = 20;

    @Bean
    SettingDefinition<Integer> filmAsksPerDaySetting() {
        return SettingDefinition.integerKey(PER_DAY.name(), 1, 5000, () -> PER_DAY_AT_START);
    }

    @Bean
    RateLimitDefinition filmAssistantMemberLimit() {
        return new RateLimitDefinition(MINUTE, PER_MINUTE, Duration.ofMinutes(1));
    }
}

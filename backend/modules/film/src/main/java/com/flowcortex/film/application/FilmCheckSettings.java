package com.flowcortex.film.application;

import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingKey;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the runtime limit on the clips a member has checked on one day, in Vietnam. A check costs the member nothing
 * but calls a paid model, so an administrator can tighten it without a restart.
 */
@Configuration(proxyBeanMethods = false)
public class FilmCheckSettings {

    static final SettingKey<Integer> PER_DAY = SettingKey.integerKey("film.check.per_day");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Never below the scenes of one film: a press is refused whole, so a longer film could not be checked on any day. */
    @Bean
    SettingDefinition<Integer> filmChecksPerDaySetting(FilmProperties properties) {
        return SettingDefinition.integerKey(PER_DAY.name(), ScriptRules.MAX_SCENES, 5000, properties::checksPerDay);
    }

    /** The day that is counted at {@code now}. */
    static LocalDate day(Instant now) {
        return LocalDate.ofInstant(now, ZONE);
    }

    /** When the count of {@code day} no longer holds. */
    static Instant reopensAt(LocalDate day) {
        return day.plusDays(1).atStartOfDay(ZONE).toInstant();
    }
}

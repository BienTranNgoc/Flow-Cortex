package com.flowcortex.film.application;

import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingKey;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the runtime limits on a member's scripts. Writing one costs the member nothing but calls paid models, so
 * an administrator can tighten them without a restart.
 */
@Configuration(proxyBeanMethods = false)
public class FilmScriptSettings {

    static final SettingKey<Integer> AT_ONCE = SettingKey.integerKey("film.script.at_once");
    static final SettingKey<Integer> PER_DAY = SettingKey.integerKey("film.script.per_day");

    @Bean
    SettingDefinition<Integer> filmScriptsAtOnceSetting(FilmProperties properties) {
        return SettingDefinition.integerKey(AT_ONCE.name(), 1, 20, properties::scriptsAtOnce);
    }

    @Bean
    SettingDefinition<Integer> filmScriptsPerDaySetting(FilmProperties properties) {
        return SettingDefinition.integerKey(PER_DAY.name(), 1, 500, properties::scriptsPerDay);
    }
}

package com.flowcortex.film.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;

/** Settings that answer the two script limits. */
final class Limits {

    private Limits() {
    }

    static Settings of(int atOnce, int perDay) {
        Settings settings = mock(Settings.class);
        when(settings.get(FilmScriptSettings.AT_ONCE))
                .thenReturn(new SettingRead<>(atOnce, atOnce, SettingSource.CONFIGURED));
        when(settings.get(FilmScriptSettings.PER_DAY))
                .thenReturn(new SettingRead<>(perDay, perDay, SettingSource.CONFIGURED));
        return settings;
    }
}

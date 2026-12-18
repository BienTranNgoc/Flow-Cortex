package com.flowcortex.user.passwordreset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.application.RateLimit;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class PasswordResetSwitchAndSettingsTest {

    @Test
    void settingsDefinesSwitchKeyWithPropertyDefault() {
        RateLimit rl = new RateLimit(5, Duration.ofHours(1));
        PasswordResetProperties props = new PasswordResetProperties(false, Duration.ofHours(1), rl, rl, rl);
        SettingDefinition<Boolean> def = new PasswordResetSettings().passwordResetEnabledSetting(props);
        assertThat(def.key()).isEqualTo(PasswordResetSettings.ENABLED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void switchRegistersPathsAndChecksRegistryState() {
        ObjectProvider<Settings> provider = mock(ObjectProvider.class);
        PasswordResetSwitch interceptor = new PasswordResetSwitch(provider);

        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(registration);
        interceptor.addInterceptors(registry);
        verify(registration).addPathPatterns("/api/v1/auth/forgot-password", "/api/v1/auth/reset-password");

        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();

        when(provider.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> interceptor.preHandle(req, res, new Object()))
                .isInstanceOf(LocalizedStatusException.class);

        Settings settings = mock(Settings.class);
        SettingRead<Boolean> off = mock(SettingRead.class);
        when(off.effective()).thenReturn(false);
        when(settings.get(PasswordResetSettings.ENABLED)).thenReturn(off);
        when(provider.getIfAvailable()).thenReturn(settings);
        assertThatThrownBy(() -> interceptor.preHandle(req, res, new Object()))
                .isInstanceOf(LocalizedStatusException.class);

        SettingRead<Boolean> on = mock(SettingRead.class);
        when(on.effective()).thenReturn(true);
        when(settings.get(PasswordResetSettings.ENABLED)).thenReturn(on);
        assertThat(interceptor.preHandle(req, res, new Object())).isTrue();
    }
}

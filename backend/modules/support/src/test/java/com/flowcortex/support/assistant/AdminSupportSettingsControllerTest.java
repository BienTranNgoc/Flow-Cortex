package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.support.assistant.AdminSupportSettingsController.AdminSettings;
import com.flowcortex.support.assistant.AdminSupportSettingsController.SettingsUpdate;
import com.flowcortex.support.config.AssistantSwitch;
import com.flowcortex.support.web.SupportCaller;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AdminSupportSettingsControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final SupportCaller caller = mock(SupportCaller.class);
    private final AssistantSwitch assistantSwitch = mock(AssistantSwitch.class);
    private final QuotaService quotas = mock(QuotaService.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AdminSupportSettingsController controller = new AdminSupportSettingsController(
            caller, assistantSwitch, quotas, users);

    @Test
    void settingsWithoutUpdaterDoesNotQueryUsers() {
        when(assistantSwitch.stamp()).thenReturn(new AssistantSwitch.Stamp(null, null));
        when(assistantSwitch.consoleEnabled()).thenReturn(true);
        when(assistantSwitch.envEnabled()).thenReturn(true);
        when(quotas.ceilingReachedToday()).thenReturn(false);
        when(quotas.dailyCeiling()).thenReturn(2000);

        AdminSettings result = controller.settings();

        assertThat(result).isEqualTo(new AdminSettings(true, null, null, true, false, 2000));
        verifyNoInteractions(users);
    }

    @Test
    void updatePersistsToggleAndResolvesUpdaterEmail() {
        UUID adminId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(caller.require(jwt))
                .thenReturn(new CurrentUser(adminId, adminId, "admin@example.com", "Admin", "ADMIN", "ACTIVE", true,
                        false));
        when(assistantSwitch.stamp()).thenReturn(new AssistantSwitch.Stamp(adminId, NOW));
        when(assistantSwitch.consoleEnabled()).thenReturn(false);
        when(assistantSwitch.envEnabled()).thenReturn(true);
        when(quotas.ceilingReachedToday()).thenReturn(true);
        when(quotas.dailyCeiling()).thenReturn(1500);
        when(users.findEmailsByIds(List.of(adminId))).thenReturn(Map.of(adminId, "admin@example.com"));

        AdminSettings result = controller.update(jwt, new SettingsUpdate(false));

        verify(assistantSwitch).setConsole(false, adminId);
        assertThat(result).isEqualTo(new AdminSettings(false, "admin@example.com", NOW, true, true, 1500));
    }
}

package com.flowcortex.settings.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingActors;
import com.flowcortex.settings.api.SettingChange;
import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingKey;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingScope;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.application.SettingHistoryEntry;
import com.flowcortex.settings.application.SettingView;
import com.flowcortex.settings.application.SettingsService;
import com.flowcortex.settings.web.AdminSettingsController.AdminSetting;
import com.flowcortex.settings.web.AdminSettingsController.AdminSettingUpdate;
import com.flowcortex.shared.web.PageView;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class AdminSettingsControllerTest {

    private SettingsService service;
    private SettingActors actors;
    private AdminSettingsController controller;

    @BeforeEach
    void setUp() {
        service = mock(SettingsService.class);
        actors = mock(SettingActors.class);
        controller = new AdminSettingsController(service, actors);
    }

    @Test
    void listUpdateResetAndHistoryMapViewsAndActorEmails() {
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        SettingDefinition<Boolean> def1 = SettingDefinition.switchKey("auth.mfa", false, () -> false);
        SettingView viewWithActor = new SettingView(
                def1,
                new SettingRead<>(true, true, SettingSource.STORED),
                true,
                new SettingChange(actorId, now));

        SettingDefinition<Boolean> def2 = SettingDefinition.switchKey("auth.signup", true, () -> true);
        SettingView viewWithoutChange = new SettingView(
                def2,
                new SettingRead<>(true, true, SettingSource.DEFAULT),
                null,
                null);

        SettingView viewWithNullActor = new SettingView(
                def2,
                new SettingRead<>(false, false, SettingSource.STORED),
                false,
                new SettingChange(null, now));

        when(service.views()).thenReturn(List.of(viewWithActor, viewWithoutChange, viewWithNullActor));
        when(actors.emailsOf(Set.of(actorId))).thenReturn(Map.of(actorId, "admin@example.com"));

        var list = controller.list();
        assertThat(list.items()).hasSize(3);
        assertThat(list.items().get(0).updatedBy()).isEqualTo("admin@example.com");
        assertThat(list.items().get(0).group()).isEqualTo("auth");
        assertThat(list.items().get(1).updatedBy()).isNull();
        assertThat(list.items().get(2).updatedBy()).isNull();

        Principal caller = () -> actorId.toString();
        var node = JsonNodeFactory.instance.booleanNode(true);
        when(service.setRaw("auth.mfa", node, actorId)).thenReturn(viewWithActor);
        AdminSetting updated = controller.update(caller, "auth.mfa", new AdminSettingUpdate(node));
        assertThat(updated.key()).isEqualTo("auth.mfa");
        assertThat(updated.updatedBy()).isEqualTo("admin@example.com");

        when(service.reset("auth.mfa", actorId)).thenReturn(viewWithoutChange);
        AdminSetting reset = controller.reset(caller, "auth.mfa");
        assertThat(reset.updatedBy()).isNull();

        PageView<SettingHistoryEntry> historyPage = new PageView<>(
                List.of(
                        new SettingHistoryEntry(false, true, actorId, "enable", now),
                        new SettingHistoryEntry(true, null, null, null, now)),
                0, 20, 2);
        when(service.history("auth.mfa", 0, 20)).thenReturn(historyPage);

        var history = controller.history("auth.mfa", 0, 20);
        assertThat(history.items()).hasSize(2);
        assertThat(history.items().get(0).changedBy()).isEqualTo("admin@example.com");
        assertThat(history.items().get(1).changedBy()).isNull();
    }
}

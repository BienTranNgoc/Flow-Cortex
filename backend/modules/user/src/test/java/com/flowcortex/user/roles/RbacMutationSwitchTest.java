package com.flowcortex.user.roles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.roles.RbacMutationSwitch.RbacOperation;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RbacMutationSwitchTest {

    private final Settings settings = mock(Settings.class);
    private final RbacMutationSwitch mutationSwitch = new RbacMutationSwitch(settings);
    private final UUID actor = UUID.randomUUID();

    @Test
    void allowsWhenEnabled() {
        when(settings.get(RbacRuntimeSettings.MUTATIONS_ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.DEFAULT));

        assertThatCode(() -> mutationSwitch.requireEnabled(RbacOperation.ROLE_CREATE, actor))
                .doesNotThrowAnyException();
    }

    @Test
    void refusesWith503WhenDisabled() {
        when(settings.get(RbacRuntimeSettings.MUTATIONS_ENABLED))
                .thenReturn(new SettingRead<>(false, false, SettingSource.STORED));

        assertThatThrownBy(() -> mutationSwitch.requireEnabled(RbacOperation.ROLE_UPDATE, actor))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> {
                    LocalizedStatusException lse = (LocalizedStatusException) ex;
                    assertThat(lse.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(lse.getDetailMessageCode()).isEqualTo("rbac.mutationsDisabled");
                });
    }

    @Test
    void refusesWith503WhenEffectiveIsNull() {
        when(settings.get(RbacRuntimeSettings.MUTATIONS_ENABLED))
                .thenReturn(new SettingRead<>(null, null, SettingSource.DEGRADED));

        assertThatThrownBy(() -> mutationSwitch.requireEnabled(RbacOperation.ROLE_DELETE, actor))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}

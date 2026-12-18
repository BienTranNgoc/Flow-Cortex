package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingScope;
import org.junit.jupiter.api.Test;

class AccountDeletionSettingKeysTest {

    @Test
    void definesEnabledAndGracePeriodSettings() {
        AccountDeletionProperties props = new AccountDeletionProperties(true, 14);
        AccountDeletionSettingKeys keys = new AccountDeletionSettingKeys();

        SettingDefinition<Boolean> enabled = keys.accountDeletionEnabledSetting(props);
        SettingDefinition<Integer> grace = keys.accountDeletionGracePeriodDaysSetting(props);

        assertThat(enabled.name()).isEqualTo(AccountDeletionSettingKeys.ENABLED.name());
        assertThat(enabled.scope()).isEqualTo(SettingScope.GENERAL);
        assertThat(grace.name()).isEqualTo(AccountDeletionSettingKeys.GRACE_PERIOD_DAYS.name());
        assertThat(grace.scope()).isEqualTo(SettingScope.GENERAL);
    }
}

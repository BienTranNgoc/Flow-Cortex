package com.flowcortex.app.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.app.features.FeatureSwitchCatalog.Reading;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeaturesControllerTest {

    @Test
    void featuresMapsCatalogReadingsIntoResponse() {
        FeatureSwitchCatalog catalog = mock(FeatureSwitchCatalog.class);
        when(catalog.read()).thenReturn(List.of(
                new Reading("emailConfirmation", null, true),
                new Reading("phoneVerification", null, false),
                new Reading("uploadContentCheck", null, true),
                new Reading("runCancellation", "workflow.run_cancellation.enabled", true),
                new Reading("credits", null, false),
                new Reading("passwordReset", "user.pw_reset.enabled", true),
                new Reading("supportWidget", "support.help_center.enabled", false),
                new Reading("supportAssistant", "support.assistant.enabled", true),
                new Reading("personalAccessTokens", null, true),
                new Reading("onboarding", null, false),
                new Reading("chat", null, true),
                new Reading("drive", null, false),
                new Reading("schedules", null, true),
                new Reading("community", null, true),
                new Reading("checkout", null, false),
                new Reading("testPayments", null, true),
                new Reading("trash", null, false),
                new Reading("telegramDelivery", null, false),
                new Reading("emailDelivery", null, true),
                new Reading("slackDelivery", null, false),
                new Reading("simulatedTopups", null, true),
                new Reading("cvStudio", null, true)));

        FeaturesController.FeaturesResponse response = new FeaturesController(catalog).features();

        assertThat(response.emailConfirmation()).isTrue();
        assertThat(response.phoneVerification()).isFalse();
        assertThat(response.uploadContentCheck()).isTrue();
        assertThat(response.runCancellation()).isTrue();
        assertThat(response.credits()).isFalse();
        assertThat(response.passwordReset()).isTrue();
        assertThat(response.supportWidget()).isFalse();
        assertThat(response.supportAssistant()).isTrue();
        assertThat(response.personalAccessTokens()).isTrue();
        assertThat(response.onboarding()).isFalse();
        assertThat(response.chat()).isTrue();
        assertThat(response.drive()).isFalse();
        assertThat(response.schedules()).isTrue();
        assertThat(response.community()).isTrue();
        assertThat(response.checkout()).isFalse();
        assertThat(response.testPayments()).isTrue();
        assertThat(response.trash()).isFalse();
        assertThat(response.telegramDelivery()).isFalse();
        assertThat(response.emailDelivery()).isTrue();
        assertThat(response.slackDelivery()).isFalse();
        assertThat(response.simulatedTopups()).isTrue();
        assertThat(response.cvStudio()).isTrue();
    }

    @Test
    void adminFeaturesListsEveryReadingWithItsSettingKey() {
        FeatureSwitchCatalog catalog = mock(FeatureSwitchCatalog.class);
        when(catalog.read()).thenReturn(List.of(
                new Reading("credits", null, false),
                new Reading("passwordReset", "user.pw_reset.enabled", true)));

        AdminFeaturesController.AdminFeatureList list = new AdminFeaturesController(catalog).list();

        assertThat(list.items()).containsExactly(
                new AdminFeaturesController.AdminFeature("credits", null, false),
                new AdminFeaturesController.AdminFeature("passwordReset", "user.pw_reset.enabled", true));
    }
}

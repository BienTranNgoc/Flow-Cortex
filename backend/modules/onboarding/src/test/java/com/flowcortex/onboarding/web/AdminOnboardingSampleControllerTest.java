package com.flowcortex.onboarding.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.application.OnboardingSampleService;
import com.flowcortex.onboarding.application.OnboardingSampleService.AdminView;
import com.flowcortex.onboarding.application.OnboardingSampleService.WorkflowRef;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AdminOnboardingSampleControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private final UUID adminId = UUID.randomUUID();
    private OnboardingSampleService sample;
    private UserDirectory userDirectory;
    private AdminOnboardingSampleController controller;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        sample = mock(OnboardingSampleService.class);
        userDirectory = mock(UserDirectory.class);
        controller = new AdminOnboardingSampleController(sample, userDirectory);
        jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(adminId.toString());
        CurrentUser admin = new CurrentUser(adminId, adminId, "admin@flowcortex.dev", "Admin", "ADMIN", "ACTIVE",
                true, false);
        when(userDirectory.findById(adminId)).thenReturn(Optional.of(admin));
    }

    @Test
    void getMapsConfiguredAndUnconfiguredSampleViews() {
        UUID workflowId = UUID.randomUUID();
        AdminView configured = new AdminView(new WorkflowRef(workflowId, "Demo"), true, null, "Hello", "en",
                "a".repeat(64), Map.of("vi", "Xin chao"), "admin@flowcortex.dev", NOW);
        when(sample.view()).thenReturn(configured);

        AdminOnboardingSample response = controller.get();
        assertThat(response.workflow().id()).isEqualTo(workflowId);
        assertThat(response.workflow().name()).isEqualTo("Demo");
        assertThat(response.shown()).isTrue();
        assertThat(response.translations()).containsEntry("vi", "Xin chao");

        AdminView empty = new AdminView(null, false, null, null, null, null, Map.of(), null, NOW);
        when(sample.view()).thenReturn(empty);

        AdminOnboardingSample emptyResponse = controller.get();
        assertThat(emptyResponse.workflow()).isNull();
        assertThat(emptyResponse.shown()).isFalse();
    }

    @Test
    void updateHandlesNonNullAndNullWorkflowId() {
        UUID workflowId = UUID.randomUUID();
        AdminView setView = new AdminView(new WorkflowRef(workflowId, "Demo"), true, null, "Hello", "en",
                "a".repeat(64), Map.of(), "admin@flowcortex.dev", NOW);
        when(sample.set(adminId, workflowId, "Hello", "en")).thenReturn(setView);

        AdminOnboardingSample updated = controller.update(jwt,
                new AdminOnboardingSampleUpdate(workflowId.toString(), "Hello", "en"));
        assertThat(updated.workflow().id()).isEqualTo(workflowId);

        AdminView clearedView = new AdminView(null, false, null, null, null, null, Map.of(), "admin@flowcortex.dev",
                NOW);
        when(sample.set(adminId, null, null, null)).thenReturn(clearedView);

        AdminOnboardingSample cleared = controller.update(jwt, new AdminOnboardingSampleUpdate(null, null, null));
        assertThat(cleared.workflow()).isNull();
    }

    @Test
    void updateTranslationDelegatesToService() {
        String hash = "a".repeat(64);
        AdminView translated = new AdminView(null, false, null, "Hello", "en", hash, Map.of("vi", "Xin chao"),
                "admin@flowcortex.dev", NOW);
        when(sample.saveTranslation(adminId, "vi", hash, "Xin chao")).thenReturn(translated);

        AdminOnboardingSample response = controller.updateTranslation(jwt, "vi",
                new AdminOnboardingSampleTranslationUpdate(hash, "Xin chao"));
        assertThat(response.translations()).containsEntry("vi", "Xin chao");
    }

    @Test
    void throwsNotFoundWhenAdminIsMissingFromUserDirectory() {
        when(userDirectory.findById(adminId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.update(jwt, new AdminOnboardingSampleUpdate(null, null, null)))
                .isInstanceOf(NotFoundException.class);
    }
}

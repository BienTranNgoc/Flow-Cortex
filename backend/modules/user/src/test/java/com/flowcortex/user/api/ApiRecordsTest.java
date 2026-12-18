package com.flowcortex.user.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.domain.AccountState;
import com.flowcortex.user.preferences.PrivacySettings;
import com.flowcortex.user.preferences.UiPreferences;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ApiRecordsTest {

    @Test
    void currentUserPasswordSetupRequiredCoversAllCombinations() {
        UUID id = UUID.randomUUID();
        assertThat(new CurrentUser(id, id, "a@b.c", "N", "MEMBER", "ACTIVE", false, false).passwordSetupRequired())
                .isTrue();
        assertThat(new CurrentUser(id, id, "a@b.c", "N", "MEMBER", "ACTIVE", true, false).passwordSetupRequired())
                .isFalse();
        assertThat(new CurrentUser(id, id, "a@b.c", "N", "MEMBER", "ACTIVE", false, true).passwordSetupRequired())
                .isFalse();
        assertThat(new CurrentUser(id, id, "a@b.c", "N", "MEMBER", "ACTIVE", true, true).passwordSetupRequired())
                .isFalse();
    }

    @Test
    void userViewSignInMethodsOfCoversAllCombinations() {
        assertThat(UserView.signInMethodsOf(true, true)).containsExactly("PASSWORD", "GOOGLE");
        assertThat(UserView.signInMethodsOf(true, false)).containsExactly("PASSWORD");
        assertThat(UserView.signInMethodsOf(false, true)).containsExactly("GOOGLE");
        assertThat(UserView.signInMethodsOf(false, false)).isEmpty();
    }

    @Test
    void userQueryNormalizesNullsAndWhitespace() {
        UserQuery defaults = new UserQuery(null, null, null, null);
        assertThat(defaults.q()).isEmpty();
        assertThat(defaults.role()).isEmpty();
        assertThat(defaults.state()).isEmpty();
        assertThat(defaults.sort()).isEqualTo(UserQuery.Sort.NEWEST);

        UserQuery custom = new UserQuery("  alice  ", Optional.of("ADMIN"), Optional.of(AccountState.ACTIVE),
                UserQuery.Sort.EMAIL);
        assertThat(custom.q()).isEqualTo("alice");
        assertThat(custom.role()).contains("ADMIN");
        assertThat(custom.state()).contains(AccountState.ACTIVE);
        assertThat(custom.sort()).isEqualTo(UserQuery.Sort.EMAIL);
    }

    @Test
    void sessionOutcomeAndAuthSessionAndRecords() {
        Instant now = Instant.parse("2026-10-29T00:00:00Z");
        AuthSession session = new AuthSession("acc", 900, "ref", now, true);
        AccessTokenResponse response = session.toResponse();
        assertThat(response.accessToken()).isEqualTo("acc");
        assertThat(response.expiresIn()).isEqualTo(900);

        SessionOutcome.Challenged challenged = new SessionOutcome.Challenged("raw-secret", Duration.ofMinutes(5));
        assertThat(challenged.toString()).doesNotContain("raw-secret").contains("***");

        UnknownRoleException ex = new UnknownRoleException("GHOST");
        assertThat(ex.getDetail().code()).isEqualTo("role.unknown");

        UUID id = UUID.randomUUID();
        assertThat(new OwnProfile("N", "F", "L", "u", now).username()).isEqualTo("u");
        assertThat(new AdminAssignee(id, "a@b.c", "N").email()).isEqualTo("a@b.c");
        assertThat(new UserStats(10, 5, 2, 1, 2, 3).total()).isEqualTo(10);
        assertThat(new PreferencesView("en", new UiPreferences(null, null),
                new PrivacySettings(null, null, null, null)).locale()).isEqualTo("en");
    }

    @Test
    void activityCursorHandlesNullAndMissingColonBranches() {
        assertThat(ActivityCursor.boundFor(null, "auth")).isEqualTo(ActivityCursor.Bound.NONE);
        ActivityCursor cursor = new ActivityCursor(Instant.parse("2026-10-29T00:00:00Z"), "auth", UUID.randomUUID());
        assertThat(ActivityCursor.boundFor(cursor, "auth").mode()).isEqualTo(ActivityCursor.Bound.Mode.TIE_BREAK);
    }
}

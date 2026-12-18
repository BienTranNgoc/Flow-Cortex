package com.flowcortex.user.authz;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GovernedPathsTest {

    @Test
    void identifiesGovernedAdminAndUserPaths() {
        assertThat(GovernedPaths.isGoverned("/api/v1/admin/roles")).isTrue();
        assertThat(GovernedPaths.isGoverned("/api/v1/users")).isTrue();
        assertThat(GovernedPaths.isGoverned("/api/v1/users/123")).isTrue();
    }

    @Test
    void rejectsNullAndNonGovernedPaths() {
        assertThat(GovernedPaths.isGoverned(null)).isFalse();
        assertThat(GovernedPaths.isGoverned("/api/v1/usersettings")).isFalse();
        assertThat(GovernedPaths.isGoverned("/api/v1/auth/login")).isFalse();
    }
}

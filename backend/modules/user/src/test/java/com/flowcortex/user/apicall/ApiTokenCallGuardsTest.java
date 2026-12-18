package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApiTokenCallGuardsTest {

    @Test
    void takesIdempotencyKeyMatchesPostAndPatchOnTokenRoutes() {
        assertThat(ApiTokenCallGuards.takesIdempotencyKey("POST", "/api/v1/workflows")).isTrue();
        assertThat(ApiTokenCallGuards.takesIdempotencyKey("PATCH", "/api/v1/workflows/{id}")).isTrue();
        assertThat(ApiTokenCallGuards.takesIdempotencyKey("DELETE", "/api/v1/workflows/{id}")).isFalse();
        assertThat(ApiTokenCallGuards.takesIdempotencyKey("GET", "/api/v1/workflows")).isFalse();
        assertThat(ApiTokenCallGuards.takesIdempotencyKey("POST", "/api/v1/admin/users")).isFalse();
    }

    @Test
    void countsAgainstDailyLimitMatchesWritesOnTokenRoutes() {
        assertThat(ApiTokenCallGuards.countsAgainstDailyLimit("POST", "/api/v1/workflows")).isTrue();
        assertThat(ApiTokenCallGuards.countsAgainstDailyLimit("DELETE", "/api/v1/runs/{id}")).isTrue();
        assertThat(ApiTokenCallGuards.countsAgainstDailyLimit("GET", "/api/v1/workflows")).isFalse();
        assertThat(ApiTokenCallGuards.countsAgainstDailyLimit("POST", "/api/v1/auth/me")).isFalse();
    }
}

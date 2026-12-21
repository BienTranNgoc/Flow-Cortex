package com.flowcortex.connector.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConnectorAuthTest {

    @Test
    void gettersExposePersistedFields() throws Exception {
        ConnectorAuth entity = new ConnectorAuth();
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");

        set(entity, "id", id);
        set(entity, "userId", userId);
        set(entity, "provider", "google");
        set(entity, "accessToken", "enc-access");
        set(entity, "refreshToken", "enc-refresh");
        set(entity, "expiresAt", now.plusSeconds(3600));
        set(entity, "scopes", List.of("scope.a"));
        set(entity, "metadata", "{\"email\":\"a@b.com\"}");
        set(entity, "active", true);
        set(entity, "usageEnabled", true);
        set(entity, "revokedAt", now);
        set(entity, "createdAt", now);
        set(entity, "updatedAt", now);

        assertThat(entity.getId()).isEqualTo(id);
        assertThat(entity.getUserId()).isEqualTo(userId);
        assertThat(entity.getProvider()).isEqualTo("google");
        assertThat(entity.getAccessToken()).isEqualTo("enc-access");
        assertThat(entity.getRefreshToken()).isEqualTo("enc-refresh");
        assertThat(entity.getExpiresAt()).isEqualTo(now.plusSeconds(3600));
        assertThat(entity.getScopes()).containsExactly("scope.a");
        assertThat(entity.getMetadata()).isEqualTo("{\"email\":\"a@b.com\"}");
        assertThat(entity.isActive()).isTrue();
        assertThat(entity.isUsageEnabled()).isTrue();
        assertThat(entity.getRevokedAt()).isEqualTo(now);
        assertThat(entity.getCreatedAt()).isEqualTo(now);
        assertThat(entity.getUpdatedAt()).isEqualTo(now);
    }

    private static void set(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}

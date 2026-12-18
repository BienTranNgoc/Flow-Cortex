package com.flowcortex.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CorsPropertiesTest {

    @Test
    void appliesDefaultsWhenListsAreNull() {
        CorsProperties props = new CorsProperties(null, null, null, null, true);

        assertThat(props.allowedOrigins()).containsExactly("http://localhost:5173");
        assertThat(props.allowedMethods()).containsExactly("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
        assertThat(props.allowedHeaders()).containsExactly("*");
        assertThat(props.exposedHeaders()).containsExactly("X-Request-Id", "X-Total-Count", "Content-Disposition");
        assertThat(props.allowCredentials()).isTrue();
    }

    @Test
    void preservesExplicitValuesWithCredentials() {
        CorsProperties props = new CorsProperties(
                List.of("https://app.example.com"),
                List.of("GET"),
                List.of("Authorization"),
                List.of("X-Request-Id"),
                true);

        assertThat(props.allowedOrigins()).containsExactly("https://app.example.com");
        assertThat(props.allowedMethods()).containsExactly("GET");
        assertThat(props.allowedHeaders()).containsExactly("Authorization");
        assertThat(props.exposedHeaders()).containsExactly("X-Request-Id");
    }

    @Test
    void rejectsWildcardOriginWhenCredentialsAllowed() {
        assertThatThrownBy(() -> new CorsProperties(List.of("*"), List.of("GET"), List.of("*"), List.of(), true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void allowsWildcardOriginWhenCredentialsDisabled() {
        CorsProperties props = new CorsProperties(List.of("*"), List.of("GET"), List.of("*"), List.of(), false);

        assertThat(props.allowedOrigins()).containsExactly("*");
        assertThat(props.allowCredentials()).isFalse();
    }
}

package com.flowcortex.user.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@WebMvcTest
@ContextConfiguration(classes = UserModuleSecurityConfigTest.TestApp.class)
class UserModuleSecurityConfigTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({UserModuleSecurityConfig.class, DummyController.class, TestProblemAdvice.class})
    static class TestApp {

        @Bean
        JwtDecoder jwtDecoder() {
            return mock(JwtDecoder.class);
        }
    }

    @RestController
    static class DummyController {

        @PostMapping("/api/v1/auth/login")
        String login() {
            return "ok";
        }

        @GetMapping("/api/v1/auth/me")
        String me() {
            return "me";
        }

        @GetMapping("/api/v1/users/forbidden")
        String forbidden() {
            throw new AccessDeniedException("denied");
        }
    }

    @RestControllerAdvice
    static class TestProblemAdvice {

        @ExceptionHandler(AuthenticationException.class)
        @ResponseStatus(HttpStatus.UNAUTHORIZED)
        void unauthorized() {
        }

        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(HttpStatus.FORBIDDEN)
        void forbidden() {
        }
    }

    @Test
    void permitsPublicAuthLoginAndRejectsUnauthenticatedMeAndHandlesAccessDenied() throws Exception {
        mvc.perform(post("/api/v1/auth/login")).andExpect(status().isOk());

        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());

        when(jwtDecoder.decode("good")).thenReturn(Jwt.withTokenValue("good")
                .header("alg", "none")
                .subject("00000000-0000-0000-0000-000000000001")
                .claim("role", "MEMBER")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build());

        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer good"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/v1/users/forbidden").with(jwt()))
                .andExpect(status().isForbidden());
    }
}

package com.flowcortex.realtime.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.realtime.api.TopicAuthorizer;
import com.flowcortex.realtime.application.RealtimeProperties;
import com.flowcortex.realtime.application.SseHub;
import com.flowcortex.realtime.application.SseHub.Admission;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

class RealtimeStreamControllerTest {

    private UserDirectory userDirectory;
    private ObjectProvider<TopicAuthorizer> authorizers;
    private SseHub hub;
    private RealtimeStreamController controller;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userDirectory = mock(UserDirectory.class);
        authorizers = mock(ObjectProvider.class);
        hub = mock(SseHub.class);
        RealtimeProperties props = new RealtimeProperties(
                Duration.ofSeconds(15), Duration.ofMinutes(2),
                new RealtimeProperties.Replay(100, Duration.ofMinutes(5)),
                4, 10, 100, 2, new RealtimeProperties.Publish(64));
        controller = new RealtimeStreamController(userDirectory, authorizers, hub, props);
    }

    @Test
    void rejectsBadSubjectAndUnknownUser() {
        Jwt badSub = jwt("not-a-uuid", Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> controller.stream(badSub, List.of("user:1"), null))
                .isInstanceOf(InvalidBearerTokenException.class);

        UUID userId = UUID.randomUUID();
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());
        Jwt unknownUser = jwt(userId.toString(), Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> controller.stream(unknownUser, List.of("user:" + userId), null))
                .isInstanceOf(LocalizedStatusException.class);
    }

    @Test
    void rejectsInvalidNotFoundMissingExpiryAndStreamLimit() {
        UUID userId = UUID.randomUUID();
        CurrentUser user = mockUser(userId);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(authorizers.orderedStream()).thenAnswer(inv -> Stream.of(authorizer(true)));

        Jwt validJwt = jwt(userId.toString(), Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> controller.stream(validJwt, List.of(), null))
                .isInstanceOf(LocalizedStatusException.class);

        when(authorizers.orderedStream()).thenAnswer(inv -> Stream.of(authorizer(false)));
        assertThatThrownBy(() -> controller.stream(validJwt, List.of("doc:1"), null))
                .isInstanceOf(NotFoundException.class);

        when(authorizers.orderedStream()).thenAnswer(inv -> Stream.of(authorizer(true)));
        Jwt noExpiry = jwt(userId.toString(), null);
        assertThatThrownBy(() -> controller.stream(noExpiry, List.of("doc:1"), null))
                .isInstanceOf(InvalidBearerTokenException.class);

        when(hub.register(eq(userId), any(), any(), any(), any(), any())).thenReturn(Admission.LIMIT_REACHED);
        assertThatThrownBy(() -> controller.stream(validJwt, List.of("doc:1"), "1"))
                .isInstanceOf(LocalizedStatusException.class);
    }

    @Test
    void admitsStreamAndSetsSseHeaders() {
        UUID userId = UUID.randomUUID();
        CurrentUser user = mockUser(userId);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(authorizers.orderedStream()).thenAnswer(inv -> Stream.of(authorizer(true)));
        when(hub.register(eq(userId), any(), any(), any(), eq("evt-1"), any())).thenReturn(Admission.OPENED);

        Jwt validJwt = jwt(userId.toString(), Instant.now().plusSeconds(60));
        var response = controller.stream(validJwt, List.of("doc:1"), "evt-1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-cache");
        assertThat(response.getHeaders().getFirst("X-Accel-Buffering")).isEqualTo("no");
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_EVENT_STREAM);
        assertThat(response.getBody()).isNotNull();
    }

    private static Jwt jwt(String subject, Instant expiresAt) {
        Jwt.Builder builder = Jwt.withTokenValue("tok").header("alg", "none").subject(subject);
        if (expiresAt != null) {
            builder.expiresAt(expiresAt);
        }
        return builder.build();
    }

    private static CurrentUser mockUser(UUID id) {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(id);
        return user;
    }

    private static TopicAuthorizer authorizer(boolean allow) {
        return new TopicAuthorizer() {
            @Override
            public boolean supports(String topic) {
                return topic.startsWith("doc:");
            }

            @Override
            public boolean authorize(UUID userId, String topic) {
                return allow;
            }
        };
    }
}

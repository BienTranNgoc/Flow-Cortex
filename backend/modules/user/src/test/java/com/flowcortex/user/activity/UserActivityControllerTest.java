package com.flowcortex.user.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.activity.UserActivityController.ActivityPageResponse;
import com.flowcortex.user.activity.UserActivityService.ActivityPage;
import com.flowcortex.user.api.ActivityCursor;
import com.flowcortex.user.api.UserActivityItem;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.LocaleResolver;

class UserActivityControllerTest {

    private final UserActivityService service = mock(UserActivityService.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final UserActivityController controller = new UserActivityController(service, messages, localeResolver);

    @Test
    void activityWithoutCursorReturnsMappedPage() {
        UUID callerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        Instant occurredAt = Instant.parse("2026-11-24T10:00:00Z");
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(callerId.toString()).build();

        UserActivityItem item = new UserActivityItem(itemId, "auth", "auth.login", "user",
                null, null, null, null, null, occurredAt);
        when(service.page(callerId, accountId, null, 50)).thenReturn(new ActivityPage(List.of(item), "next-tok"));

        ResponseEntity<ActivityPageResponse> response = controller.activity(jwt, accountId, 50, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().nextCursor()).isEqualTo("next-tok");
        assertThat(response.getBody().items()).hasSize(1);
        assertThat(response.getBody().items().get(0).id()).isEqualTo(itemId);
        assertThat(response.getBody().items().get(0).source()).isEqualTo("auth");
    }

    @Test
    void activityDecodesValidCursor() {
        UUID callerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(callerId.toString()).build();
        ActivityCursor cursor = new ActivityCursor(Instant.parse("2026-11-24T10:00:00Z"), "auth", UUID.randomUUID());

        when(service.page(callerId, accountId, cursor, 10)).thenReturn(new ActivityPage(List.of(), null));

        ResponseEntity<ActivityPageResponse> response = controller.activity(jwt, accountId, 10, cursor.encode());

        verify(service).page(callerId, accountId, cursor, 10);
        assertThat(response.getBody().items()).isEmpty();
        assertThat(response.getBody().nextCursor()).isNull();
    }

    @Test
    void malformedCursorThrowsAndFormatsValidationProblemDetail() {
        UUID callerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(callerId.toString()).build();

        assertThatThrownBy(() -> controller.activity(jwt, accountId, 50, "not-a-valid-cursor"))
                .isInstanceOf(RuntimeException.class)
                .satisfies(ex -> {
                    MockHttpServletRequest request = new MockHttpServletRequest();
                    when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
                    when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH))
                            .thenReturn("Validation failed");
                    when(messages.getMessage("validation.wrongType", null, Locale.ENGLISH))
                            .thenReturn("Invalid format");

                    ProblemDetail detail = invokeHandler(ex, request);
                    assertThat(detail.getStatus()).isEqualTo(400);
                    assertThat(detail.getDetail()).isEqualTo("Validation failed");
                    assertThat(detail.getProperties()).containsEntry("errors", Map.of("cursor", "Invalid format"));
                });
    }

    private ProblemDetail invokeHandler(Throwable ex, MockHttpServletRequest request) {
        try {
            var method = UserActivityController.class.getDeclaredMethod("invalidCursor",
                    ex.getClass(), jakarta.servlet.http.HttpServletRequest.class);
            method.setAccessible(true);
            return (ProblemDetail) method.invoke(controller, ex, request);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}

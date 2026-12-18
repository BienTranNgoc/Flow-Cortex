package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.LocaleResolver;

class ApiTokenCallProblemHandlerTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final ApiTokenCallProblemHandler handler = new ApiTokenCallProblemHandler(messages, localeResolver);

    @Test
    void formatsProblemDetailWithFieldErrors() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        ApiTokenCallProblemException ex = ApiTokenCallProblemException.keyInvalid();
        when(messages.getMessage(ex.localizedDetail(), Locale.ENGLISH)).thenReturn("Validation failed");
        LocalizedMessage fieldMsg = ex.fieldErrors().get(IdempotencyKey.HEADER);
        when(messages.getMessage(fieldMsg, Locale.ENGLISH)).thenReturn("Invalid key");

        ProblemDetail detail = handler.problem(ex, request);

        assertThat(detail.getStatus()).isEqualTo(400);
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getDetail()).isEqualTo("Validation failed");
        assertThat(detail.getProperties()).containsEntry("code", "validation-failed");
        assertThat(detail.getProperties().get("errors")).isEqualTo(Map.of(IdempotencyKey.HEADER, "Invalid key"));
    }

    @Test
    void omitsErrorsPropertyWhenFieldErrorsAreEmpty() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        ApiTokenCallProblemException ex = ApiTokenCallProblemException.keyReused();
        when(messages.getMessage(ex.localizedDetail(), Locale.ENGLISH)).thenReturn("Key reused");

        ProblemDetail detail = handler.problem(ex, request);

        assertThat(detail.getStatus()).isEqualTo(422);
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/idempotency-key-reused"));
        assertThat(detail.getProperties()).containsEntry("code", "idempotency-key-reused")
                .doesNotContainKey("errors");
    }
}

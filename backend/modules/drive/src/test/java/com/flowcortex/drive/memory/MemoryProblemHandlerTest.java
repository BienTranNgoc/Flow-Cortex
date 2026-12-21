package com.flowcortex.drive.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.LocaleResolver;

class MemoryProblemHandlerTest {

    @Test
    void refusedReturnsLocalizedValidationProblemDetail() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH)).thenReturn("Validation failed");
        when(messages.getMessage("drive.value.invalid", null, Locale.ENGLISH)).thenReturn("Invalid value");

        MemoryProblemHandler handler = new MemoryProblemHandler(messages, localeResolver);
        ProblemDetail detail = handler.refused(
                new MemoryRequestException(Map.of("time", "drive.value.invalid")), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getDetail()).isEqualTo("Validation failed");
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("time", "Invalid value"));
    }
}

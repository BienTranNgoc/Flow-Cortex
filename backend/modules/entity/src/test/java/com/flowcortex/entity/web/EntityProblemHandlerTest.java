package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.application.EntityValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.LocaleResolver;

class EntityProblemHandlerTest {

    @Test
    void translatesFieldErrorsIntoValidationProblemDetail() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("entity.name.required", null, Locale.ENGLISH)).thenReturn("Name is required");
        when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH)).thenReturn("Validation failed");

        EntityProblemHandler handler = new EntityProblemHandler(messages, localeResolver);
        ProblemDetail detail = handler.invalid(
                new EntityValidationException(Map.of("name", "entity.name.required")), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getDetail()).isEqualTo("Validation failed");
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("name", "Name is required"));
    }
}

package com.flowcortex.trash.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.LocaleResolver;

class TrashProblemHandlerTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final TrashProblemHandler handler = new TrashProblemHandler(messages, localeResolver);

    @Test
    void invalidRequestReturns400WithFieldErrorForEverySupportedField() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(eq("problem.validationFailed"), eq(null), eq(Locale.ENGLISH)))
                .thenReturn("Validation failed");
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH)))
                .thenAnswer(inv -> ((LocalizedMessage) inv.getArgument(0)).code());

        for (String field : List.of("type", "q", "sort", "page", "size", "items", "next")) {
            ProblemDetail detail = handler.invalidRequest(new TrashInvalidRequestException(field), request);
            assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
            assertThat(detail.getProperties()).containsEntry("errors", Map.of(field, "trash.errors." + field));
        }
    }

    @Test
    void unknownFieldThrowsIllegalState() {
        TrashInvalidRequestException exception = new TrashInvalidRequestException("unknown");
        assertThatThrownBy(exception::reason).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void conflictReturns409WithResolvedMessage() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("custom.conflict", null, "custom.conflict", Locale.ENGLISH))
                .thenReturn("Name already exists");

        ProblemDetail detail = handler.conflict(new TrashConflictException("custom.conflict"), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(detail.getDetail()).isEqualTo("Name already exists");
    }

    @Test
    void unreadableBodyMapsEmptyEndpointToNextAndOthersToItems() {
        HttpServletRequest emptyReq = mock(HttpServletRequest.class);
        when(emptyReq.getRequestURI()).thenReturn("/api/v1/trash/empty");
        HttpServletRequest restoreReq = mock(HttpServletRequest.class);
        when(restoreReq.getRequestURI()).thenReturn("/api/v1/trash/restore");
        when(localeResolver.resolveLocale(any())).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH))).thenReturn("invalid");

        HttpMessageNotReadableException ex = mock(HttpMessageNotReadableException.class);
        assertThat(handler.unreadableBody(ex, emptyReq).getProperties())
                .containsEntry("errors", Map.of("next", "invalid"));
        assertThat(handler.unreadableBody(ex, restoreReq).getProperties())
                .containsEntry("errors", Map.of("items", "invalid"));
    }

    @Test
    void unreadableParameterNamesTheBadParameter() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH))).thenReturn("bad page");
        MethodArgumentTypeMismatchException ex = mock(MethodArgumentTypeMismatchException.class);
        when(ex.getName()).thenReturn("page");

        ProblemDetail detail = handler.unreadableParameter(ex, request);
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("page", "bad page"));
    }
}

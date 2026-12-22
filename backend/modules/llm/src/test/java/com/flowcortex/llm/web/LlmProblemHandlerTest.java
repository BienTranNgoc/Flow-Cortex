package com.flowcortex.llm.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.TextPriceConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.LocaleResolver;

class LlmProblemHandlerTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);

    @Test
    void rendersLlmProblemWithoutFieldErrors() {
        LocalizedMessage detailMsg = new LocalizedMessage("llm.problem.providerNotFound", "gemini");
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(detailMsg, Locale.ENGLISH)).thenReturn("Provider gemini not found");

        LlmProblemException ex = new LlmProblemException(HttpStatus.NOT_FOUND, "ai-provider-not-found", detailMsg);
        ProblemDetail problem = new LlmProblemHandler(messages, localeResolver).problem(ex, request);

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getDetail()).isEqualTo("Provider gemini not found");
        assertThat(problem.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/ai-provider-not-found"));
        assertThat(problem.getProperties()).containsEntry("code", "ai-provider-not-found");
        assertThat(problem.getProperties()).doesNotContainKey("errors");
    }

    @Test
    void rendersLlmProblemWithLocalizedFieldErrors() {
        LocalizedMessage detailMsg = new LocalizedMessage("llm.problem.modelInvalid");
        LocalizedMessage fieldMsg = new LocalizedMessage("llm.field.providerUnregistered");
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(detailMsg, Locale.ENGLISH)).thenReturn("Model invalid");
        when(messages.getMessage(fieldMsg, Locale.ENGLISH)).thenReturn("Provider not registered");

        LlmProblemException ex = new LlmProblemException(HttpStatus.BAD_REQUEST, "llm-model-invalid", detailMsg)
                .withFieldErrors(Map.of("providerKey", fieldMsg));
        ProblemDetail problem = new LlmProblemHandler(messages, localeResolver).problem(ex, request);

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getProperties()).containsEntry("code", "llm-model-invalid");
        assertThat(problem.getProperties()).containsEntry("errors", Map.of("providerKey", "Provider not registered"));
    }

    @Test
    void rendersTextPriceConflictAs409Problem() {
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("ai.textPrice.conflict", null, Locale.ENGLISH)).thenReturn("Concurrent price change");

        ProblemDetail problem = new TextPriceProblemHandler(messages, localeResolver)
                .conflict(new TextPriceConflictException("overlap"), request);

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getDetail()).isEqualTo("Concurrent price change");
        assertThat(problem.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/text_price_conflict"));
        assertThat(problem.getProperties()).containsEntry("code", "text_price_conflict");
    }
}

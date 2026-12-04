package com.flowcortex.workflow.web;

import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.workflow.api.InvalidStepPositionException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.LocaleResolver;

/**
 * A step position outside the list renders like a field validation failure naming {@code position}. Ordered first:
 * the shared handler's catch-all would otherwise turn it into a 500.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class StepPositionRejectionHandler {

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    StepPositionRejectionHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(InvalidStepPositionException.class)
    ProblemDetail rejected(InvalidStepPositionException e, HttpServletRequest request) {
        Locale locale = localeResolver.resolveLocale(request);
        return GlobalExceptionHandler.validationFailed(messages.getMessage("problem.validationFailed", null, locale),
                Map.of("position", messages.getMessage(e.detail(), locale)));
    }
}

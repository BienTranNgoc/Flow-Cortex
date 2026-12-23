package com.flowcortex.credit.web;

import com.flowcortex.credit.application.CreditLedgerPages.InvalidQueryException;
import com.flowcortex.shared.web.GlobalExceptionHandler;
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

/** A ledger query that cannot be answered is a 400 naming the parameter; ordered before the shared catch-all. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class CreditLedgerQueryHandler {

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    CreditLedgerQueryHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(InvalidQueryException.class)
    ProblemDetail invalid(InvalidQueryException e, HttpServletRequest request) {
        Locale locale = localeResolver.resolveLocale(request);
        return GlobalExceptionHandler.validationFailed(messages.getMessage("problem.validationFailed", null, locale),
                Map.of(e.parameter(), messages.getMessage(e.reason(), locale)));
    }
}

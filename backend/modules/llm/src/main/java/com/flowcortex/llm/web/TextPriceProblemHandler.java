package com.flowcortex.llm.web;

import com.flowcortex.credit.api.TextPriceConflictException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.LocaleResolver;

/**
 * Turns a refused price change into a 409 problem. Ordered first and scoped to the text price routes: the shared
 * handler's catch-all would otherwise answer a 500, and no other route throws this exception.
 */
@RestControllerAdvice(assignableTypes = AdminAiTextPricesController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class TextPriceProblemHandler {

    private static final Logger LOG = LoggerFactory.getLogger(TextPriceProblemHandler.class);
    private static final URI PROBLEM_BASE = URI.create("https://flow-cortex.dev/problems/");
    private static final String CODE = "text_price_conflict";

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    TextPriceProblemHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(TextPriceConflictException.class)
    ProblemDetail conflict(TextPriceConflictException e, HttpServletRequest request) {
        LOG.warn("Text price change refused: {}", e.getMessage());
        Locale locale = localeResolver.resolveLocale(request);
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                messages.getMessage("ai.textPrice.conflict", null, locale));
        detail.setType(PROBLEM_BASE.resolve(CODE));
        detail.setProperty("code", CODE);
        return detail;
    }
}

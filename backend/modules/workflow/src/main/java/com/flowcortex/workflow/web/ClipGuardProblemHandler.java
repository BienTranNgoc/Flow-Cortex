package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.ClipDailyLimitException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.LocaleResolver;

/**
 * The two clip start refusals. The text names neither the provider nor the licence nor the address: a member only
 * learns that clips are not offered from here, or that the day's runs are used.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ClipGuardProblemHandler {

    private static final URI REGION_BLOCKED = URI.create("https://flow-cortex.dev/problems/clip-region-blocked");
    private static final URI DAILY_LIMIT = URI.create("https://flow-cortex.dev/problems/clip-daily-limit");

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    ClipGuardProblemHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(ClipRegionBlockedException.class)
    ProblemDetail regionBlocked(ClipRegionBlockedException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                messages.getMessage(ClipRegionBlockedException.MESSAGE_KEY, null, localeResolver.resolveLocale(request)));
        detail.setType(REGION_BLOCKED);
        detail.setProperty("code", ClipRegionBlockedException.CODE);
        return detail;
    }

    @ExceptionHandler(ClipDailyLimitException.class)
    ProblemDetail dailyLimit(ClipDailyLimitException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                messages.getMessage(ClipDailyLimitException.MESSAGE_KEY, new Object[] {e.limit()},
                        localeResolver.resolveLocale(request)));
        detail.setType(DAILY_LIMIT);
        detail.setProperty("code", ClipDailyLimitException.CODE);
        detail.setProperty("limit", e.limit());
        detail.setProperty("reopensAt", e.reopensAt().toString());
        return detail;
    }
}

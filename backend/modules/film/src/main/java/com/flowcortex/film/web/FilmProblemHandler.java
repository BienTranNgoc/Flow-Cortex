package com.flowcortex.film.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowcortex.film.application.FilmAskLimitException;
import com.flowcortex.film.application.FilmCheckLimitException;
import com.flowcortex.film.application.FilmPriceChangedException;
import com.flowcortex.film.application.FilmScriptLimitException;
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

/** The film refusals that carry a number beside their sentence. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class FilmProblemHandler {

    private static final URI CONFLICT = URI.create("https://flow-cortex.dev/problems/conflict");
    private static final URI SCRIPT_LIMIT = URI.create("https://flow-cortex.dev/problems/film-script-limit");
    private static final URI CHECK_LIMIT = URI.create("https://flow-cortex.dev/problems/film-check-limit");
    private static final URI ASK_LIMIT = URI.create("https://flow-cortex.dev/problems/film-ask-limit");

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    FilmProblemHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(FilmPriceChangedException.class)
    ProblemDetail priceChanged(FilmPriceChangedException e, HttpServletRequest request) {
        ProblemDetail detail = new PriceProblem(e.credits());
        detail.setDetail(messages.getMessage(e.getDetail(), localeResolver.resolveLocale(request)));
        detail.setType(CONFLICT);
        detail.setProperty("code", e.getCode());
        return detail;
    }

    /** A field of its own, not a property: the page reads {@code null} as an unknown price, so it must be sent. */
    private static final class PriceProblem extends ProblemDetail {

        private final Long credits;

        private PriceProblem(Long credits) {
            super(HttpStatus.CONFLICT.value());
            setTitle(HttpStatus.CONFLICT.getReasonPhrase());
            this.credits = credits;
        }

        @JsonInclude(JsonInclude.Include.ALWAYS)
        public Long getCredits() {
            return credits;
        }
    }

    @ExceptionHandler(FilmScriptLimitException.class)
    ProblemDetail scriptLimit(FilmScriptLimitException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                messages.getMessage(e.detail(), localeResolver.resolveLocale(request)));
        detail.setType(SCRIPT_LIMIT);
        detail.setProperty("code", e.code());
        detail.setProperty("limit", e.limit());
        if (e.reopensAt() != null) {
            detail.setProperty("reopensAt", e.reopensAt().toString());
        }
        return detail;
    }

    @ExceptionHandler(FilmCheckLimitException.class)
    ProblemDetail checkLimit(FilmCheckLimitException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                messages.getMessage(e.detail(), localeResolver.resolveLocale(request)));
        detail.setType(CHECK_LIMIT);
        detail.setProperty("code", FilmCheckLimitException.CODE);
        detail.setProperty("limit", e.limit());
        detail.setProperty("reopensAt", e.reopensAt().toString());
        return detail;
    }

    @ExceptionHandler(FilmAskLimitException.class)
    ProblemDetail askLimit(FilmAskLimitException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                messages.getMessage(e.detail(), localeResolver.resolveLocale(request)));
        detail.setType(ASK_LIMIT);
        detail.setProperty("code", e.code());
        detail.setProperty("limit", e.limit());
        detail.setProperty("reopensAt", e.reopensAt().toString());
        return detail;
    }
}

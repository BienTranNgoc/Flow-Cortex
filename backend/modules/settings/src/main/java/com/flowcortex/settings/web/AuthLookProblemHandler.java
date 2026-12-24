package com.flowcortex.settings.web;

import com.flowcortex.settings.api.SettingActors;
import com.flowcortex.settings.application.AuthLookConflictException;
import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.LocaleResolver;

/** A refused schedule change: 409 with its code and, under {@code period}, the period that stands in the way. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class AuthLookProblemHandler {

    private static final URI CONFLICT_TYPE = URI.create("https://flow-cortex.dev/problems/conflict");

    /** Looked up when needed: a web test slice loads this advice without the module that owns accounts. */
    private final ObjectProvider<SettingActors> actors;
    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    AuthLookProblemHandler(ObjectProvider<SettingActors> actors, MessageSource messages,
            LocaleResolver localeResolver) {
        this.actors = actors;
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(AuthLookConflictException.class)
    ProblemDetail conflict(AuthLookConflictException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                messages.getMessage(e.getDetail(), localeResolver.resolveLocale(request)));
        detail.setType(CONFLICT_TYPE);
        detail.setProperty("code", e.getCode());
        Period period = e.period();
        if (period != null) {
            Map<UUID, String> emails = period.updatedBy() == null ? Map.of()
                    : actors.getObject().emailsOf(List.of(period.updatedBy()));
            detail.setProperty("period", AuthLookPeriodResponse.of(period, e.at(), emails));
        }
        return detail;
    }
}

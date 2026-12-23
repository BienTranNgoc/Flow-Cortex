package com.flowcortex.billing.vietqr;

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

/** Answers 409 with the open order; ordered first because the shared catch-all would turn it into a 500. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class TopupProblemHandler {

    private static final URI TYPE = URI.create("https://flow-cortex.dev/problems/open-order-exists");
    private static final URI RESEND_TYPE = URI.create("https://flow-cortex.dev/problems/no-notice-to-resend");

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    TopupProblemHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(NoNoticeToResendException.class)
    ProblemDetail noNoticeToResend(HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                messages.getMessage("billing.noNoticeToResend", null, localeResolver.resolveLocale(request)));
        detail.setType(RESEND_TYPE);
        detail.setProperty("code", "no_notice_to_resend");
        return detail;
    }

    @ExceptionHandler(PlanRefusedException.class)
    ProblemDetail planRefused(PlanRefusedException e, HttpServletRequest request) {
        String code = e.samePlan() ? "plan_already_active" : "plan_change_not_allowed";
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, messages.getMessage(
                e.samePlan() ? "billing.planAlreadyActive" : "billing.planChangeNotAllowed", null,
                localeResolver.resolveLocale(request)));
        detail.setType(URI.create("https://flow-cortex.dev/problems/" + code.replace('_', '-')));
        detail.setProperty("code", code);
        detail.setProperty("planId", e.planId());
        detail.setProperty("endsAt", e.endsAt().toString());
        return detail;
    }

    @ExceptionHandler(OpenOrderExistsException.class)
    ProblemDetail openOrderExists(OpenOrderExistsException e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                messages.getMessage("billing.openOrderExists", null, localeResolver.resolveLocale(request)));
        detail.setType(TYPE);
        detail.setProperty("code", "open_order_exists");
        detail.setProperty("orderId", e.open().id().toString());
        detail.setProperty("description", e.open().description());
        detail.setProperty("amount", e.open().amountVnd());
        detail.setProperty("expiresAt", e.open().expiresAt().toString());
        return detail;
    }
}

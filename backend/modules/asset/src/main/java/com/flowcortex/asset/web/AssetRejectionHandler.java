package com.flowcortex.asset.web;

import com.flowcortex.asset.application.AssetInUse;
import com.flowcortex.asset.domain.AssetRequestRejected;
import com.flowcortex.asset.web.AssetResponses.AssetUsageEntitiesResponse;
import com.flowcortex.media.api.UploadRejectedException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.MessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.LocaleResolver;

/** A refused library parameter or file renders like any field validation failure: a 400 whose {@code errors} names it. */
@RestControllerAdvice(assignableTypes = {AssetsController.class, AssetUploadsController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
class AssetRejectionHandler {

    private static final URI VALIDATION_FAILED = URI.create("https://flow-cortex.dev/problems/validation-failed");
    private static final URI CONFLICT = URI.create("https://flow-cortex.dev/problems/conflict");

    private final MessageSource messages;
    private final LocaleResolver localeResolver;

    AssetRejectionHandler(MessageSource messages, LocaleResolver localeResolver) {
        this.messages = messages;
        this.localeResolver = localeResolver;
    }

    @ExceptionHandler(AssetRequestRejected.class)
    ProblemDetail rejected(AssetRequestRejected e, HttpServletRequest request) {
        return invalid(e.parameter(), request);
    }

    /** A body that is missing or is not JSON is refused as {@code body}, like any other unusable field. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadable(HttpServletRequest request) {
        return invalid("body", request);
    }

    /** Entities still name the asset: the 409 carries them so the member can see what holds it back. */
    @ExceptionHandler(AssetInUse.class)
    ProblemDetail inUse(AssetInUse e, HttpServletRequest request) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                messages.getMessage("asset.inUse", null, localeResolver.resolveLocale(request)));
        detail.setType(CONFLICT);
        detail.setProperty("code", "asset.inUse");
        detail.setProperty("usage", AssetUsageEntitiesResponse.from(e.entities()));
        return detail;
    }

    /** A type, size or content the library does not take, on the field that names it. */
    @ExceptionHandler(UploadRejectedException.class)
    ProblemDetail refused(UploadRejectedException e, HttpServletRequest request) {
        Locale locale = localeResolver.resolveLocale(request);
        return validationFailed(e.field(), messages.getMessage(e.detail(), locale), locale);
    }

    private ProblemDetail invalid(String parameter, HttpServletRequest request) {
        Locale locale = localeResolver.resolveLocale(request);
        return validationFailed(parameter,
                messages.getMessage("asset.query.invalid", new Object[] {parameter}, locale), locale);
    }

    private ProblemDetail validationFailed(String field, String message, Locale locale) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                messages.getMessage("problem.validationFailed", null, locale));
        detail.setType(VALIDATION_FAILED);
        detail.setProperty("errors", Map.of(field, message));
        return detail;
    }
}

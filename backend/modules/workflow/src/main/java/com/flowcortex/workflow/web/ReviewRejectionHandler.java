package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.InvalidReviewException;
import java.net.URI;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A refused review renders like a field validation failure, so the form shows each sentence on the
 * line it names. Ordered first: the shared handler's catch-all would otherwise turn it into a 500.
 */
@RestControllerAdvice(assignableTypes = ReviewTasksController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class ReviewRejectionHandler {

    private static final URI VALIDATION_FAILED = URI.create("https://flow-cortex.dev/problems/validation-failed");

    @ExceptionHandler(InvalidReviewException.class)
    ProblemDetail rejected(InvalidReviewException e) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed");
        detail.setType(VALIDATION_FAILED);
        detail.setProperty("errors", e.errors());
        return detail;
    }
}

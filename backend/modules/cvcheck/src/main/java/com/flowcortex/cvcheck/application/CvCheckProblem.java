package com.flowcortex.cvcheck.application;

import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A refusal before any model call. The reason is a stable code the client maps to its own copy; a 429 carries
 * {@code Retry-After}.
 */
public class CvCheckProblem extends ResponseStatusException {

    private final HttpHeaders headers = new HttpHeaders();

    private CvCheckProblem(HttpStatus status, String reason) {
        super(status, reason);
    }

    /** 503 {@code cv-check-disabled}: the kill switch is off. */
    static CvCheckProblem disabled() {
        return new CvCheckProblem(HttpStatus.SERVICE_UNAVAILABLE, "cv-check-disabled");
    }

    /** 429 {@code cv-check-rate-limited}: the member's per-minute budget is spent. */
    static CvCheckProblem rateLimited(Duration wait) {
        return retryAfter(new CvCheckProblem(HttpStatus.TOO_MANY_REQUESTS, "cv-check-rate-limited"), wait);
    }

    /** 429 {@code cv-check-quota}: the member's daily budget is spent. */
    static CvCheckProblem quotaExhausted(Instant resetsAt, Instant now) {
        return retryAfter(new CvCheckProblem(HttpStatus.TOO_MANY_REQUESTS, "cv-check-quota"),
                Duration.between(now, resetsAt));
    }

    public static CvCheckProblem studioDisabled() {
        return new CvCheckProblem(HttpStatus.SERVICE_UNAVAILABLE, "cv-studio-disabled");
    }

    public static CvCheckProblem runNotFound() {
        return new CvCheckProblem(HttpStatus.NOT_FOUND, "cv-run-not-found");
    }

    /** Also answers for a document or version of another member. */
    public static CvCheckProblem documentNotFound() {
        return new CvCheckProblem(HttpStatus.NOT_FOUND, "cv-document-not-found");
    }

    public static CvCheckProblem documentInvalid() {
        return new CvCheckProblem(HttpStatus.BAD_REQUEST, "cv-document-invalid");
    }

    /** 409 with the current document as the {@code document} property. */
    public static CvCheckProblem documentChanged(Object document) {
        CvCheckProblem problem = new CvCheckProblem(HttpStatus.CONFLICT, "cv-document-changed");
        problem.getBody().setProperty("document", document);
        return problem;
    }

    public static CvCheckProblem fileInvalid() {
        return new CvCheckProblem(HttpStatus.BAD_REQUEST, "cv-file-invalid");
    }

    public static CvCheckProblem noText() {
        return new CvCheckProblem(HttpStatus.UNPROCESSABLE_CONTENT, "cv-no-text");
    }

    public static CvCheckProblem notACv() {
        return new CvCheckProblem(HttpStatus.UNPROCESSABLE_CONTENT, "cv-not-a-cv");
    }

    public static CvCheckProblem tooLong() {
        return new CvCheckProblem(HttpStatus.BAD_REQUEST, "cv-too-long");
    }

    private static CvCheckProblem retryAfter(CvCheckProblem problem, Duration wait) {
        problem.headers.set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, wait.toSeconds())));
        return problem;
    }

    @Override
    public HttpHeaders getHeaders() {
        return headers;
    }
}

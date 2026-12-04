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

    private static CvCheckProblem retryAfter(CvCheckProblem problem, Duration wait) {
        problem.headers.set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, wait.toSeconds())));
        return problem;
    }

    @Override
    public HttpHeaders getHeaders() {
        return headers;
    }
}

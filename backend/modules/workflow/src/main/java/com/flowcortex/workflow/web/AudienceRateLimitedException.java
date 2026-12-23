package com.flowcortex.workflow.web;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** A member asked the simulated viewers too often; {@code Retry-After} says when the next ask is let in. */
class AudienceRateLimitedException extends LocalizedStatusException {

    private final HttpHeaders headers = new HttpHeaders();

    AudienceRateLimitedException(Duration wait) {
        super(HttpStatus.TOO_MANY_REQUESTS, new LocalizedMessage("audience.rateLimited"));
        headers.set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, wait.toSeconds())));
    }

    @Override
    public HttpHeaders getHeaders() {
        return headers;
    }
}

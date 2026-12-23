package com.flowcortex.billing.checkout;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** 429 Problem Detail with a {@code Retry-After} header in whole seconds (at least 1). */
class CheckoutRateLimitedException extends LocalizedStatusException {

    private final long retryAfterSeconds;

    CheckoutRateLimitedException(Duration wait) {
        super(HttpStatus.TOO_MANY_REQUESTS, new LocalizedMessage("billing.checkout.rateLimited"));
        this.retryAfterSeconds = Math.max(1, wait.plusNanos(999_999_999L).toSeconds());
    }

    @Override
    public HttpHeaders getHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        return headers;
    }
}

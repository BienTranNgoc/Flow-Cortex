package com.flowcortex.connector.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.shared.web.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.LocaleResolver;

class ConnectorExceptionAdviceTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final ConnectorExceptionAdvice advice = new ConnectorExceptionAdvice(messages, localeResolver);

    @Test
    void statusMapsEveryReasonToItsHttpStatus() {
        assertThat(ConnectorExceptionAdvice.status(Reason.INVALID_INPUT)).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ConnectorExceptionAdvice.status(Reason.OUT_OF_BASE_URL)).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ConnectorExceptionAdvice.status(Reason.SUSPENDED)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(ConnectorExceptionAdvice.status(Reason.NOT_CONNECTED)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ConnectorExceptionAdvice.status(Reason.USAGE_DISABLED)).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ConnectorExceptionAdvice.status(Reason.CREDENTIAL_UNREADABLE)).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ConnectorExceptionAdvice.status(Reason.REFUSED)).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(ConnectorExceptionAdvice.status(Reason.RATE_LIMITED)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ConnectorExceptionAdvice.status(Reason.TURNED_OFF)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ConnectorExceptionAdvice.status(Reason.UPSTREAM_UNAVAILABLE)).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void connectorBuildsProblemDetailWithOptionalProviderReasonAndRetryAfterHeader() {
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        LocalizedMessage msg = new LocalizedMessage("connector.rateLimited");
        when(messages.getMessage(msg, Locale.ENGLISH)).thenReturn("Slow down");

        ConnectorException rateLimited = new ConnectorException(Reason.RATE_LIMITED, true, msg, "rateLimited",
                Duration.ofMillis(1200));
        ResponseEntity<ProblemDetail> limitedResponse = advice.connector(rateLimited, request);

        assertThat(limitedResponse.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(limitedResponse.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
        ProblemDetail problem = limitedResponse.getBody();
        assertThat(problem).isNotNull();
        assertThat(problem.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/connector-rate-limited"));
        assertThat(problem.getDetail()).isEqualTo("Slow down");
        assertThat(problem.getProperties()).containsEntry("code", "RATE_LIMITED")
                .containsEntry("retryable", true)
                .containsEntry("reason", "rateLimited");

        ConnectorException zeroRetry = new ConnectorException(Reason.RATE_LIMITED, true, msg, null, Duration.ZERO);
        assertThat(advice.connector(zeroRetry, request).getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");

        ConnectorException noRetryAfter = new ConnectorException(Reason.RATE_LIMITED, true, msg, null, null);
        ResponseEntity<ProblemDetail> noHeader = advice.connector(noRetryAfter, request);
        assertThat(noHeader.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        assertThat(noHeader.getBody().getProperties()).doesNotContainKey("reason");

        ConnectorException plain = ConnectorException.of(Reason.NOT_CONNECTED);
        when(messages.getMessage(plain.detail(), Locale.ENGLISH)).thenReturn("Missing");
        ResponseEntity<ProblemDetail> notFound = advice.connector(plain, request);
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        assertThat(notFound.getBody().getProperties()).containsEntry("code", "NOT_CONNECTED")
                .containsEntry("retryable", false).doesNotContainKey("reason");
    }
}

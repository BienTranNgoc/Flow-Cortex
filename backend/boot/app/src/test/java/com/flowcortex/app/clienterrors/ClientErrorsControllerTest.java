package com.flowcortex.app.clienterrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.LocaleResolver;

class ClientErrorsControllerTest {

    private RateLimiters rateLimiters;
    private RateLimiter limiter;
    private ClientErrorReportValidator validator;
    private ClientErrorTelemetry telemetry;

    @BeforeEach
    void setUp() {
        rateLimiters = mock(RateLimiters.class);
        limiter = mock(RateLimiter.class);
        when(rateLimiters.named(ClientErrorRateLimits.CLIENT_ERRORS_IP)).thenReturn(limiter);
        when(limiter.tryAcquire(anyString())).thenReturn(Optional.empty());
        validator = mock(ClientErrorReportValidator.class);
        telemetry = mock(ClientErrorTelemetry.class);
    }

    private ClientErrorsController controller(boolean enabled) {
        ClientErrorsProperties props = new ClientErrorsProperties(
                enabled, new ClientErrorsProperties.PerIp(10, Duration.ofMinutes(1)));
        return new ClientErrorsController(props, rateLimiters, validator, telemetry);
    }

    @Test
    void disabledIntakeReturnsSilently() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        controller(false).reportClientError(request);

        verify(limiter, never()).tryAcquire(anyString());
        verify(telemetry, never()).accepted(any());
    }

    @Test
    void rateLimitedAddressThrowsRateLimitedException() {
        when(limiter.tryAcquire("127.0.0.1")).thenReturn(Optional.of(Duration.ofMillis(1500)));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");

        assertThatThrownBy(() -> controller(true).reportClientError(request))
                .isInstanceOfSatisfying(ClientErrorsRateLimitedException.class, e -> {
                    assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.RATE_LIMITED);
                    assertThat(e.retryAfterSeconds()).isEqualTo(2L);
                });
    }

    @Test
    void rejectsNullInvalidAndNonPlainTextContentTypes() {
        ClientErrorsController ctrl = controller(true);

        MockHttpServletRequest noType = new MockHttpServletRequest();
        assertThatThrownBy(() -> ctrl.reportClientError(noType))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.CONTENT_TYPE));

        MockHttpServletRequest badType = new MockHttpServletRequest();
        badType.setContentType("not/a/valid;type");
        assertThatThrownBy(() -> ctrl.reportClientError(badType))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.CONTENT_TYPE));

        MockHttpServletRequest jsonType = new MockHttpServletRequest();
        jsonType.setContentType("application/json");
        assertThatThrownBy(() -> ctrl.reportClientError(jsonType))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.CONTENT_TYPE));
    }

    @Test
    void rejectsOversizeInvalidUtf8AndUnreadableBodies() throws IOException {
        ClientErrorsController ctrl = controller(true);

        MockHttpServletRequest oversize = new MockHttpServletRequest();
        oversize.setContentType("text/plain;charset=UTF-8");
        oversize.setContent(new byte[ClientErrorsController.MAX_BODY_BYTES + 1]);
        assertThatThrownBy(() -> ctrl.reportClientError(oversize))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.TOO_LARGE));

        MockHttpServletRequest badUtf8 = new MockHttpServletRequest();
        badUtf8.setContentType("text/plain");
        badUtf8.setContent(new byte[] {(byte) 0xFF, (byte) 0xFE});
        assertThatThrownBy(() -> ctrl.reportClientError(badUtf8))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.UNREADABLE));

        HttpServletRequest failing = mock(HttpServletRequest.class);
        when(failing.getRemoteAddr()).thenReturn("127.0.0.1");
        when(failing.getContentType()).thenReturn("text/plain");
        when(failing.getInputStream()).thenReturn(new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return false;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
            }

            @Override
            public int read() throws IOException {
                throw new IOException("boom");
            }
        });
        assertThatThrownBy(() -> ctrl.reportClientError(failing))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.UNREADABLE));
    }

    @Test
    void validationRefusalThrowsAndValidReportCallsTelemetry() {
        ClientErrorsController ctrl = controller(true);

        MockHttpServletRequest invalidReq = new MockHttpServletRequest();
        invalidReq.setContentType("text/plain");
        invalidReq.setContent("{}".getBytes(StandardCharsets.UTF_8));
        when(validator.validate("{}")).thenReturn(ClientErrorReportValidator.Result.refused(ClientErrorRefusal.INVALID));
        assertThatThrownBy(() -> ctrl.reportClientError(invalidReq))
                .isInstanceOfSatisfying(ClientErrorRefusedException.class,
                        e -> assertThat(e.refusal()).isEqualTo(ClientErrorRefusal.INVALID));

        ClientErrorReport report = new ClientErrorReport(
                ClientErrorReport.Kind.RENDER, ClientErrorReport.App.MEMBER, "TypeError", "/home", "en");
        MockHttpServletRequest okReq = new MockHttpServletRequest();
        okReq.setContentType("text/plain;charset=UTF-8");
        okReq.setContent("{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        when(validator.validate("{\"ok\":true}")).thenReturn(ClientErrorReportValidator.Result.accepted(report));

        ctrl.reportClientError(okReq);

        verify(telemetry).accepted(any(ClientErrorReport.class));
    }

    @Test
    void problemHandlerFormatsStandardAndRateLimitedRefusals() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(anyString(), any(), any(Locale.class))).thenReturn("localized detail");

        ClientErrorsProblemHandler handler = new ClientErrorsProblemHandler(messages, localeResolver);

        ResponseEntity<ProblemDetail> invalid = handler.handle(
                new ClientErrorRefusedException(ClientErrorRefusal.INVALID), request);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalid.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(invalid.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
        assertThat(invalid.getBody().getProperties()).containsEntry("code", "client_error_invalid");

        ResponseEntity<ProblemDetail> limited = handler.handle(
                new ClientErrorsRateLimitedException(Duration.ofMillis(10)), request);
        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(limited.getBody().getProperties()).containsEntry("code", "client_error_rate_limited");
    }

    @Test
    void telemetryCountsSanitizesAndSwallowsFailures() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ClientErrorTelemetry realTelemetry = new ClientErrorTelemetry(registry);

        realTelemetry.accepted(new ClientErrorReport(
                ClientErrorReport.Kind.QUERY, ClientErrorReport.App.ADMIN, "Err\nName", "/route\t1", null));
        realTelemetry.accepted(new ClientErrorReport(
                ClientErrorReport.Kind.RENDER, ClientErrorReport.App.MEMBER, "Err", "/r", "vi\r"));

        assertThat(registry.get("client_errors").tag("kind", "query").tag("app", "admin").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("client_errors").tag("kind", "render").tag("app", "member").counter().count())
                .isEqualTo(1.0);

        MeterRegistry broken = mock(MeterRegistry.class);
        when(broken.counter(anyString(), any(String[].class))).thenThrow(new RuntimeException("meter down"));
        ClientErrorTelemetry brokenTelemetry = new ClientErrorTelemetry(broken);
        brokenTelemetry.accepted(new ClientErrorReport(
                ClientErrorReport.Kind.RENDER, ClientErrorReport.App.MEMBER, "Err", "/r", "en"));
        brokenTelemetry.accepted(null);
    }

    @Test
    void rateLimitsBeanBuildsDefinitionFromProperties() {
        ClientErrorsProperties props = new ClientErrorsProperties(
                true, new ClientErrorsProperties.PerIp(15, Duration.ofSeconds(30)));

        var def = new ClientErrorRateLimits().clientErrorsIpLimit(props);

        assertThat(def.name()).isEqualTo(ClientErrorRateLimits.CLIENT_ERRORS_IP);
        assertThat(def.capacity()).isEqualTo(15);
        assertThat(def.period()).isEqualTo(Duration.ofSeconds(30));
    }
}

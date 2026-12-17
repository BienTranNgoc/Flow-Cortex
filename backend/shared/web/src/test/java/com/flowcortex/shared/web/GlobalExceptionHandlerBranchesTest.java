package com.flowcortex.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.persistence.OptimisticLockException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.metadata.ConstraintDescriptor;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

class GlobalExceptionHandlerBranchesTest {

    private StaticMessageSource messages;
    private LocaleResolver localeResolver;
    private GlobalExceptionHandler handler;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        messages = new StaticMessageSource();
        messages.addMessage("problem.conflict.concurrentUpdate", Locale.ENGLISH, "Concurrent update");
        messages.addMessage("problem.unauthenticated", Locale.ENGLISH, "Unauthenticated");
        messages.addMessage("problem.forbidden", Locale.ENGLISH, "Forbidden");
        messages.addMessage("problem.adminDisabled", Locale.ENGLISH, "Admin disabled");
        messages.addMessage("auth.mfaRequired", Locale.ENGLISH, "MFA required");
        messages.addMessage("problem.validationFailed", Locale.ENGLISH, "Validation failed");
        messages.addMessage("problem.unexpected", Locale.ENGLISH, "Unexpected");
        messages.addMessage("validation.wrongType", Locale.ENGLISH, "Wrong type");
        messages.addMessage("err.item", Locale.ENGLISH, "Item problem");
        messages.addMessage("err.field", Locale.ENGLISH, "Field problem");

        localeResolver = mock(LocaleResolver.class);
        when(localeResolver.resolveLocale(org.mockito.ArgumentMatchers.any())).thenReturn(Locale.ENGLISH);
        handler = new GlobalExceptionHandler(messages, localeResolver);
        request = new MockHttpServletRequest("POST", "/api/v1/items");
    }

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void handlesNotFoundConflictAndUnprocessableWithAndWithoutOptionalProperties() {
        ProblemDetail nfNoCode = handler.handleNotFound(new NotFoundException(new LocalizedMessage("err.item")), request);
        assertThat(nfNoCode.getProperties()).isNullOrEmpty();

        ProblemDetail nfWithCode = handler.handleNotFound(
                new NotFoundException(new LocalizedMessage("err.item"), "MISSING"), request);
        assertThat(nfWithCode.getProperties()).containsEntry("code", "MISSING");

        ProblemDetail cfNoCode = handler.handleConflict(new ConflictException(new LocalizedMessage("err.item")), request);
        assertThat(cfNoCode.getProperties()).isNullOrEmpty();

        ProblemDetail cfWithCode = handler.handleConflict(
                new ConflictException(new LocalizedMessage("err.item"), "DUP"), request);
        assertThat(cfWithCode.getProperties()).containsEntry("code", "DUP");

        ProblemDetail upEmpty = handler.handleUnprocessable(
                new UnprocessableEntityException(new LocalizedMessage("err.item"), null), request);
        assertThat(upEmpty.getProperties()).isNullOrEmpty();

        ProblemDetail upFull = handler.handleUnprocessable(
                new UnprocessableEntityException(
                        new LocalizedMessage("err.item"),
                        "STATE",
                        Map.of("name", new LocalizedMessage("err.field")),
                        Map.of("name", "TAKEN")),
                request);
        assertThat(upFull.getProperties()).containsEntry("code", "STATE");
        assertThat(upFull.getProperties()).containsKey("errors");
        assertThat(upFull.getProperties()).containsKey("reasons");
    }

    @Test
    void handlesSecurityLockOptimisticAndUnexpectedExceptions() {
        assertThat(handler.handleOptimisticLock(new OptimisticLockException("lost"), request).getStatus())
                .isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(handler.handleUnauthenticated(new BadCredentialsException("bad"), request).getStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(handler.handleAccessDenied(new AccessDeniedException("denied"), request).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(handler.handleAdminDisabled(new AdminDisabledException(), request).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN.value());

        ProblemDetail mfa = handler.handleMfaRequired(new MfaRequiredException(true), request);
        assertThat(mfa.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(mfa.getProperties()).containsEntry("enrolled", true);

        Instant until = Instant.parse("2026-01-01T00:00:00Z");
        ProblemDetail locked = handler.handleAccountLocked(
                new AccountLockedException(new LocalizedMessage("err.item"), until), request);
        assertThat(locked.getStatus()).isEqualTo(HttpStatus.LOCKED.value());
        assertThat(locked.getProperties()).containsEntry("lockedUntil", until);

        ResponseEntity<ProblemDetail> unexpected = handler.handleUnexpected(new RuntimeException("boom"), request);
        assertThat(unexpected.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesConstraintViolationWithBoundRequestAndCustomVsDefaultTemplate()
            throws NoSuchMethodException, NoSuchFieldException {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        NotBlank annotation = SampleBean.class.getDeclaredField("name").getAnnotation(NotBlank.class);

        ConstraintViolation<SampleBean> custom = mock(ConstraintViolation.class);
        ConstraintDescriptor<NotBlank> customDesc = mock(ConstraintDescriptor.class);
        Path customPath = mock(Path.class);
        when(customPath.toString()).thenReturn("customField");
        when(custom.getPropertyPath()).thenReturn(customPath);
        doReturn(customDesc).when(custom).getConstraintDescriptor();
        when(customDesc.getAnnotation()).thenReturn(annotation);
        when(custom.getMessageTemplate()).thenReturn("custom.template");
        when(custom.getMessage()).thenReturn("Custom message");

        ConstraintViolation<SampleBean> fallback = mock(ConstraintViolation.class);
        ConstraintDescriptor<NotBlank> fallbackDesc = mock(ConstraintDescriptor.class);
        Path fallbackPath = mock(Path.class);
        when(fallbackPath.toString()).thenReturn("defaultField");
        when(fallback.getPropertyPath()).thenReturn(fallbackPath);
        doReturn(fallbackDesc).when(fallback).getConstraintDescriptor();
        when(fallbackDesc.getAnnotation()).thenReturn(annotation);
        when(fallbackDesc.getAttributes()).thenReturn(Map.of("message", "ignored", "extra", 42));
        when(fallback.getMessageTemplate()).thenReturn(NotBlank.class.getMethod("message").getDefaultValue().toString());
        when(fallback.getMessage()).thenReturn("Default fallback");

        ProblemDetail pd = handler.handleConstraintViolation(
                new ConstraintViolationException(Set.of(custom, fallback)));

        assertThat((Map<String, String>) pd.getProperties().get("errors"))
                .containsEntry("customField", "Custom message")
                .containsEntry("defaultField", "Default fallback");
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesTypeMismatchNotReadableAndErrorResponseWithNonServletWebRequest() {
        WebRequest nonServlet = mock(WebRequest.class);
        TypeMismatchException anonymousMismatch = new TypeMismatchException("abc", Integer.class);
        ResponseEntity<Object> mismatchResp = handler.handleTypeMismatch(
                anonymousMismatch, new HttpHeaders(), HttpStatus.BAD_REQUEST, nonServlet);
        ProblemDetail mismatchBody = (ProblemDetail) mismatchResp.getBody();
        assertThat((Map<String, String>) mismatchBody.getProperties().get("errors"))
                .containsEntry("request", "Wrong type");

        MismatchedInputException noPropCause = mock(MismatchedInputException.class);
        when(noPropCause.getPath()).thenReturn(List.of(new JacksonException.Reference(new Object(), "")));
        HttpMessageNotReadableException plainUnreadable = new HttpMessageNotReadableException(
                "bad", noPropCause, mock(HttpInputMessage.class));
        assertThat(handler.handleHttpMessageNotReadable(
                        plainUnreadable, new HttpHeaders(), HttpStatus.BAD_REQUEST, new ServletWebRequest(request))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        MismatchedInputException propCause = mock(MismatchedInputException.class);
        when(propCause.getPath()).thenReturn(List.of(new JacksonException.Reference(new Object(), "flag")));
        HttpMessageNotReadableException fieldUnreadable = new HttpMessageNotReadableException(
                "bad", propCause, mock(HttpInputMessage.class));
        ProblemDetail fieldBody = (ProblemDetail) handler.handleHttpMessageNotReadable(
                fieldUnreadable, new HttpHeaders(), HttpStatus.BAD_REQUEST, new ServletWebRequest(request)).getBody();
        assertThat((Map<String, String>) fieldBody.getProperties().get("errors"))
                .containsEntry("flag", "Wrong type");

        ErrorResponseException errResp = new ErrorResponseException(HttpStatus.GONE);
        assertThat(handler.handleErrorResponseException(
                        errResp, new HttpHeaders(), HttpStatus.GONE, new ServletWebRequest(request))
                .getStatusCode()).isEqualTo(HttpStatus.GONE);
    }

    private static class SampleBean {
        @NotBlank
        private String name;
    }
}

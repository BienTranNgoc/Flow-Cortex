package com.flowcortex.onboarding.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.HandlerMethod;

class SampleBindingRefusalLogTest {

    private SampleBindingRefusalLog resolver;
    private HttpServletRequest request;
    private HttpServletResponse response;

    @BeforeEach
    void setUp() {
        resolver = new SampleBindingRefusalLog();
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void ignoresNonHandlerMethodsAndOtherControllers() {
        Exception unreadable = new HttpMessageNotReadableException("bad", mock(HttpInputMessage.class));

        assertThat(resolver.resolveException(request, response, new Object(), unreadable)).isNull();

        HandlerMethod otherHandler = mock(HandlerMethod.class);
        when(otherHandler.getBeanType()).thenReturn((Class) OnboardingController.class);
        assertThat(resolver.resolveException(request, response, otherHandler, unreadable)).isNull();
    }
}

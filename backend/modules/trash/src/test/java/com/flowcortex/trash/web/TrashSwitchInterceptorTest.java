package com.flowcortex.trash.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.trash.application.TrashProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class TrashSwitchInterceptorTest {

    @Test
    void registersTrashPathPatterns() {
        @SuppressWarnings("unchecked")
        ObjectProvider<TrashProperties> provider = mock(ObjectProvider.class);
        TrashSwitchInterceptor interceptor = new TrashSwitchInterceptor(provider);
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(registration);

        interceptor.addInterceptors(registry);

        verify(registration).addPathPatterns("/api/v1/trash", "/api/v1/trash/**");
    }

    @Test
    void preHandleRejectsWhenPropertiesMissingOrDisabled() {
        @SuppressWarnings("unchecked")
        ObjectProvider<TrashProperties> provider = mock(ObjectProvider.class);
        TrashSwitchInterceptor interceptor = new TrashSwitchInterceptor(provider);
        HttpServletRequest req = mock(HttpServletRequest.class);
        HttpServletResponse res = mock(HttpServletResponse.class);

        when(provider.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> interceptor.preHandle(req, res, new Object()))
                .isInstanceOf(LocalizedStatusException.class)
                .extracting(e -> ((LocalizedStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        when(provider.getIfAvailable()).thenReturn(new TrashProperties(false, Duration.ofDays(30),
                Duration.ofDays(3), Duration.ofHours(1), Duration.ofHours(1)));
        assertThatThrownBy(() -> interceptor.preHandle(req, res, new Object()))
                .isInstanceOf(LocalizedStatusException.class);
    }

    @Test
    void preHandleAllowsWhenEnabled() {
        @SuppressWarnings("unchecked")
        ObjectProvider<TrashProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(new TrashProperties(true, Duration.ofDays(30),
                Duration.ofDays(3), Duration.ofHours(1), Duration.ofHours(1)));
        TrashSwitchInterceptor interceptor = new TrashSwitchInterceptor(provider);

        assertThat(interceptor.preHandle(mock(HttpServletRequest.class), mock(HttpServletResponse.class), new Object()))
                .isTrue();
    }
}

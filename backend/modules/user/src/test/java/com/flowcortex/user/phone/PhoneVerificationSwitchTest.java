package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class PhoneVerificationSwitchTest {

    @Test
    void registersOnMePhonePaths() {
        PhoneVerificationSwitch sw = new PhoneVerificationSwitch(true);
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(sw)).thenReturn(registration);

        sw.addInterceptors(registry);

        verify(registration).addPathPatterns("/api/v1/me/phone", "/api/v1/me/phone/**");
    }

    @Test
    void allowsWhenEnabledAndThrows503WhenDisabled() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertThat(new PhoneVerificationSwitch(true).preHandle(req, res, new Object())).isTrue();

        assertThatThrownBy(() -> new PhoneVerificationSwitch(false).preHandle(req, res, new Object()))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}

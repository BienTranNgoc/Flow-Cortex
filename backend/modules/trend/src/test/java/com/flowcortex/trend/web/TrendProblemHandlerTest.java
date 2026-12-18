package com.flowcortex.trend.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.LocaleResolver;

class TrendProblemHandlerTest {

    @Test
    @SuppressWarnings("unchecked")
    void problemRendersDetailPropertiesAndOptionalFieldErrors() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.addMessage("trend.inUse", Locale.ENGLISH, "In use");
        messages.addMessage("trend.field", Locale.ENGLISH, "Invalid field");
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);

        TrendProblemHandler handler = new TrendProblemHandler(messages, localeResolver);

        TrendProblemException withoutErrors = new TrendProblemException(
                HttpStatus.CONFLICT, "category-in-use", new LocalizedMessage("trend.inUse"))
                .with("templateCount", 4);
        assertThat(withoutErrors.localizedDetail()).isEqualTo(withoutErrors.detail());

        ProblemDetail pd1 = handler.problem(withoutErrors, request);
        assertThat(pd1.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(pd1.getProperties()).containsEntry("code", "category-in-use");
        assertThat(pd1.getProperties()).containsEntry("templateCount", 4);
        assertThat(pd1.getProperties()).doesNotContainKey("errors");

        TrendProblemException withErrors = new TrendProblemException(
                HttpStatus.UNPROCESSABLE_CONTENT, "key-exhausted", new LocalizedMessage("trend.inUse"))
                .withFieldErrors(Map.of("nameVi", new LocalizedMessage("trend.field")));
        ProblemDetail pd2 = handler.problem(withErrors, request);
        assertThat((Map<String, String>) pd2.getProperties().get("errors"))
                .containsEntry("nameVi", "Invalid field");
    }
}

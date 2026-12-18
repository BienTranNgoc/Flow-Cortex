package com.flowcortex.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.LocaleResolver;

class WebTypesAndExceptionsTest {

    @AfterEach
    void resetRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void pageViewMapTransformsItemsAndPreservesMetadata() {
        PageView<Integer> page = new PageView<>(List.of(1, 2), 1, 10, 25);

        PageView<String> mapped = page.map(String::valueOf);

        assertThat(mapped.items()).containsExactly("1", "2");
        assertThat(mapped.page()).isEqualTo(1);
        assertThat(mapped.size()).isEqualTo(10);
        assertThat(mapped.total()).isEqualTo(25);
    }

    @Test
    void mfaRequiredExceptionExposesEnrollmentFlag() {
        assertThat(new MfaRequiredException(true).isEnrolled()).isTrue();
        assertThat(new MfaRequiredException(false).isEnrolled()).isFalse();
    }

    @Test
    void unprocessableEntityExceptionHandlesNullAndNonNullMaps() {
        LocalizedMessage detail = new LocalizedMessage("err.detail");
        UnprocessableEntityException withNulls = new UnprocessableEntityException(detail, "CODE", null, null);
        assertThat(withNulls.getDetail()).isEqualTo(detail);
        assertThat(withNulls.localizedDetail()).isEqualTo(detail);
        assertThat(withNulls.getCode()).isEqualTo("CODE");
        assertThat(withNulls.getErrors()).isEmpty();
        assertThat(withNulls.getReasons()).isEmpty();

        UnprocessableEntityException twoArgs = new UnprocessableEntityException(detail, null);
        assertThat(twoArgs.getCode()).isNull();
        assertThat(twoArgs.getErrors()).isEmpty();

        Map<String, LocalizedMessage> errors = Map.of("email", new LocalizedMessage("err.email"));
        Map<String, String> reasons = Map.of("email", "INVALID");
        UnprocessableEntityException fourArgs = new UnprocessableEntityException(detail, "C", errors, reasons);
        assertThat(fourArgs.getErrors()).isEqualTo(errors);
        assertThat(fourArgs.getReasons()).isEqualTo(reasons);
    }

    @Test
    void conflictAndNotFoundExposeDetailAndCode() {
        LocalizedMessage detail = new LocalizedMessage("err.key", (Object[]) null);
        assertThat(detail.getArguments()).isEmpty();
        assertThat(detail.getDefaultMessage()).isNull();

        ConflictException conflict = new ConflictException(detail);
        assertThat(conflict.getDetail()).isEqualTo(detail);
        assertThat(conflict.localizedDetail()).isEqualTo(detail);
        assertThat(conflict.getCode()).isNull();

        NotFoundException notFound = new NotFoundException(detail, "NOT_FOUND");
        assertThat(notFound.getDetail()).isEqualTo(detail);
        assertThat(notFound.localizedDetail()).isEqualTo(detail);
        assertThat(notFound.getCode()).isEqualTo("NOT_FOUND");
    }

    @Test
    void requestLocaleUsesBoundRequestOrDefaultsToEnglish() {
        LocaleResolver resolver = mock(LocaleResolver.class);
        RequestLocale requestLocale = new RequestLocale(resolver);

        assertThat(requestLocale.current()).isEqualTo(LocaleConfig.DEFAULT_LOCALE);

        MockHttpServletRequest request = new MockHttpServletRequest();
        when(resolver.resolveLocale(request)).thenReturn(Locale.forLanguageTag("vi"));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertThat(requestLocale.current()).isEqualTo(Locale.forLanguageTag("vi"));
    }
}

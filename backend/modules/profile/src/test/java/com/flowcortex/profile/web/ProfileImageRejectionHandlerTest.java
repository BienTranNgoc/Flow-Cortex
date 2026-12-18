package com.flowcortex.profile.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.LocaleResolver;

class ProfileImageRejectionHandlerTest {

    @Test
    @SuppressWarnings("unchecked")
    void preservesCustomFieldNameWhenNotUploadIds() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.addMessage("problem.validationFailed", Locale.ENGLISH, "Validation failed");
        messages.addMessage("media.tooLarge", Locale.ENGLISH, "Too large");
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);

        ProfileImageRejectionHandler handler = new ProfileImageRejectionHandler(messages, localeResolver);
        ProblemDetail detail = handler.rejected(
                new UploadRejectedException("customField", new LocalizedMessage("media.tooLarge")), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat((Map<String, String>) detail.getProperties().get("errors"))
                .containsEntry("customField", "Too large");
    }
}

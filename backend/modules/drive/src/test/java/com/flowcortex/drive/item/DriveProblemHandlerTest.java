package com.flowcortex.drive.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.LocaleResolver;

class DriveProblemHandlerTest {

    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final DriveProblemHandler handler = new DriveProblemHandler(messages, localeResolver);

    @BeforeEach
    void setUp() {
        when(localeResolver.resolveLocale(request)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH)).thenReturn("Validation failed");
    }

    @Test
    void invalidFormatsDriveValidationErrorsAsProblemDetail() {
        when(messages.getMessage("drive.name.invalid", null, Locale.ENGLISH)).thenReturn("Name invalid");

        ProblemDetail detail = handler.invalid(
                new DriveValidationException(Map.of("name", "drive.name.invalid")), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getDetail()).isEqualTo("Validation failed");
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("name", "Name invalid"));
    }

    @Test
    void rejectedFormatsUploadRejectedExceptionAsProblemDetail() {
        LocalizedMessage message = new LocalizedMessage("drive.contentType.mismatch");
        when(messages.getMessage(message, Locale.ENGLISH)).thenReturn("Type mismatch");

        ProblemDetail detail = handler.rejected(new UploadRejectedException("contentType", message), request);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(detail.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(detail.getProperties()).containsEntry("errors", Map.of("contentType", "Type mismatch"));
    }
}

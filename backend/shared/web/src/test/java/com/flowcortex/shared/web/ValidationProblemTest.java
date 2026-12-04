package com.flowcortex.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** {@link GlobalExceptionHandler#validationFailed}: the 400 a module's own handler shares with bean validation. */
class ValidationProblemTest {

    @Test
    void isA400OfTheValidationFailedTypeWithTheDetailAndTheErrorsByField() {
        ProblemDetail problem = GlobalExceptionHandler.validationFailed("Validation failed",
                Map.of("position", "The position must be from 1 to 3"));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(problem.getType()).isEqualTo(URI.create("https://flow-cortex.dev/problems/validation-failed"));
        assertThat(problem.getDetail()).isEqualTo("Validation failed");
        assertThat(problem.getProperties()).containsEntry("errors", Map.of("position", "The position must be from 1 to 3"));
    }
}

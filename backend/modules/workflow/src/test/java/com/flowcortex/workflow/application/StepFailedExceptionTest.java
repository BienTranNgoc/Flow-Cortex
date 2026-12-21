package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StepFailedExceptionTest {

    @Test
    void constructsWithAndWithoutCause() {
        StepFailedException simple = new StepFailedException("bad_input", "Missing field");
        assertThat(simple.code()).isEqualTo("bad_input");
        assertThat(simple.getMessage()).isEqualTo("Missing field");
        assertThat(simple.getCause()).isNull();

        RuntimeException cause = new RuntimeException("root");
        StepFailedException withCause = new StepFailedException("io_error", "Read failed", cause);
        assertThat(withCause.code()).isEqualTo("io_error");
        assertThat(withCause.getMessage()).isEqualTo("Read failed");
        assertThat(withCause.getCause()).isSameAs(cause);
    }
}

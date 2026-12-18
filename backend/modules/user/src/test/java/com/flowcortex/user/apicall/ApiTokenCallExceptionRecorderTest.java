package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiTokenCallExceptionRecorderTest {

    private final ApiTokenCallExceptionRecorder recorder = new ApiTokenCallExceptionRecorder();

    @Test
    void recordsExceptionOnPendingCallAndReturnsNull() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        PendingCall pending = new PendingCall();
        request.setAttribute(PendingCall.ATTRIBUTE, pending);
        RuntimeException ex = new RuntimeException("boom");

        assertThat(recorder.resolveException(request, new MockHttpServletResponse(), null, ex)).isNull();
        assertThat(pending.exception()).isSameAs(ex);
    }

    @Test
    void ignoresRequestsWithoutPendingCallAttribute() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        assertThat(recorder.resolveException(request, new MockHttpServletResponse(), null, new RuntimeException("boom")))
                .isNull();
    }

    @Test
    void runsAtHighestPrecedence() {
        assertThat(recorder.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }
}

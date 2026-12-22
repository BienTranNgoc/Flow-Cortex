package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;

class CurrentTraceTest {

    @Test
    void returnsCurrentSpanTraceIdOrRandomWhenNoSpan() {
        String random = CurrentTrace.idFor(Tracer.NOOP);
        assertThat(random).matches("[0-9a-f]{32}");

        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext ctx = mock(TraceContext.class);
        String activeId = "0123456789abcdef0123456789abcdef";
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(ctx);
        when(ctx.traceId()).thenReturn(activeId);

        assertThat(CurrentTrace.idFor(tracer)).isEqualTo(activeId);
    }
}

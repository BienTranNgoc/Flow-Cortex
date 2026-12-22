package com.flowcortex.app.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.api.OpenTelemetry;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.endpoint.web.PathMappedEndpoints;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ObservabilityComponentsTest {

    @Test
    @SuppressWarnings("unchecked")
    void traceIdFilterAddsHeaderWhenSpanPresentAndSkipsWhenAbsent() throws Exception {
        ObjectProvider<Tracer> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            java.util.function.Supplier<Tracer> supplier = inv.getArgument(0);
            return supplier.get();
        });
        TraceIdResponseFilter noopFilter = new TraceIdResponseFilter(emptyProvider);
        MockHttpServletResponse noSpanRes = new MockHttpServletResponse();
        FilterChain chain1 = mock(FilterChain.class);
        MockHttpServletRequest req1 = new MockHttpServletRequest();

        noopFilter.doFilterInternal(req1, noSpanRes, chain1);

        assertThat(noSpanRes.getHeader(TraceIdResponseFilter.TRACE_ID_HEADER)).isEmpty();
        verify(chain1).doFilter(req1, noSpanRes);

        Tracer nullSpanTracer = mock(Tracer.class);
        when(nullSpanTracer.currentSpan()).thenReturn(null);
        ObjectProvider<Tracer> nullSpanProvider = mock(ObjectProvider.class);
        when(nullSpanProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(nullSpanTracer);
        TraceIdResponseFilter nullSpanFilter = new TraceIdResponseFilter(nullSpanProvider);
        MockHttpServletResponse nullSpanRes = new MockHttpServletResponse();
        FilterChain chainNull = mock(FilterChain.class);
        MockHttpServletRequest reqNull = new MockHttpServletRequest();

        nullSpanFilter.doFilterInternal(reqNull, nullSpanRes, chainNull);

        assertThat(nullSpanRes.getHeader(TraceIdResponseFilter.TRACE_ID_HEADER)).isNull();
        verify(chainNull).doFilter(reqNull, nullSpanRes);

        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext ctx = mock(TraceContext.class);
        when(ctx.traceId()).thenReturn("abc123trace");
        when(span.context()).thenReturn(ctx);
        when(tracer.currentSpan()).thenReturn(span);
        ObjectProvider<Tracer> presentProvider = mock(ObjectProvider.class);
        when(presentProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(tracer);

        TraceIdResponseFilter activeFilter = new TraceIdResponseFilter(presentProvider);
        MockHttpServletResponse withSpanRes = new MockHttpServletResponse();
        FilterChain chain2 = mock(FilterChain.class);
        MockHttpServletRequest req2 = new MockHttpServletRequest();

        activeFilter.doFilterInternal(req2, withSpanRes, chain2);

        assertThat(withSpanRes.getHeader(TraceIdResponseFilter.TRACE_ID_HEADER)).isEqualTo("abc123trace");
        verify(chain2).doFilter(req2, withSpanRes);
    }

    @Test
    void appenderInstallerInstallsNoopOpenTelemetry() {
        OpenTelemetryAppenderInstaller installer = new OpenTelemetryAppenderInstaller(OpenTelemetry.noop());
        installer.afterPropertiesSet();
    }

    @Test
    void metricsPipelineAssertionHandlesReadyExceptionAndLogException() {
        PathMappedEndpoints endpoints = mock(PathMappedEndpoints.class);
        when(endpoints.getEndpoint(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new RuntimeException("endpoint failure"));
        MetricsPipelineAssertion assertion = new MetricsPipelineAssertion(new SimpleMeterRegistry(), endpoints);

        assertion.onReady();
        MetricsPipelineAssertion.log(null);
    }
}

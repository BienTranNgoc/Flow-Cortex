package com.flowcortex.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void generatesUuidWhenHeaderMissingAndClearsMdc() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/items");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seenInChain.set(MDC.get(RequestIdFilter.MDC_KEY)));

        String echoed = response.getHeader(RequestIdFilter.REQUEST_ID_HEADER);
        assertThat(echoed).isNotNull();
        assertThat(UUID.fromString(echoed)).isNotNull();
        assertThat(seenInChain.get()).isEqualTo(echoed);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void reusesValidTrimmedHeaderWithAllAllowedCharacters() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/items");
        request.addHeader(RequestIdFilter.REQUEST_ID_HEADER, "  abcXYZ019-_.  ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {});

        assertThat(response.getHeader(RequestIdFilter.REQUEST_ID_HEADER)).isEqualTo("abcXYZ019-_.");
    }

    @Test
    void rejectsBlankTooLongAndInvalidHeaderValues() throws ServletException, IOException {
        for (String bad : new String[] {"   ", "a".repeat(65), "bad\nline", "bad id", "bad@id", "bad/id", "bad\\id"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/items");
            request.addHeader(RequestIdFilter.REQUEST_ID_HEADER, bad);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, (req, res) -> {});

            String echoed = response.getHeader(RequestIdFilter.REQUEST_ID_HEADER);
            assertThat(echoed).isNotEqualTo(bad.trim());
            assertThat(UUID.fromString(echoed)).isNotNull();
        }
    }

    @Test
    void clearsMdcEvenWhenChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/items");
        request.addHeader(RequestIdFilter.REQUEST_ID_HEADER, "req-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain failingChain = (req, res) -> {
            throw new ServletException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failingChain))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }
}

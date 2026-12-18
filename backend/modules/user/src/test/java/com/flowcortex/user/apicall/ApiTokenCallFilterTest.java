package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.PersonalAccessTokenAuthenticator;
import com.flowcortex.user.apicall.ApiTokenCall.Outcome;
import com.flowcortex.user.apicall.IdempotencyDecision.Row;
import com.flowcortex.user.apicall.IdempotencyDecision.State;
import com.flowcortex.user.apicall.IdempotencyStore.Entry;
import com.flowcortex.user.apicall.JdbcApiTokenCallWriter.DayCounts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.ModelAndView;

class ApiTokenCallFilterTest {

    private static final Instant NOW = Instant.parse("2026-11-15T15:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TOKEN_ID = UUID.randomUUID();

    private final JdbcApiTokenCallWriter calls = mock(JdbcApiTokenCallWriter.class);
    private final IdempotencyStore idempotency = mock(IdempotencyStore.class);
    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private ApiTokenCallFilter filter(int dailyWriteLimit, int dailyCreateLimit, long maxBodyBytes,
            long maxStoredBytes) {
        ApiTokenCallsProperties props = new ApiTokenCallsProperties(
                dailyWriteLimit,
                dailyCreateLimit,
                Duration.ofDays(30),
                Duration.ofHours(24),
                Duration.ofMinutes(2),
                DataSize.ofBytes(maxBodyBytes),
                DataSize.ofBytes(maxStoredBytes));
        return new ApiTokenCallFilter(props, calls, idempotency, CLOCK, resolver);
    }

    private ApiTokenCallFilter defaultFilter() {
        return filter(0, 0, 1024, 1024);
    }

    private static Jwt patJwt() {
        return Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject(USER_ID.toString())
                .claim(PersonalAccessTokenAuthenticator.AUTH_CLAIM, PersonalAccessTokenAuthenticator.AUTH_PAT)
                .claim(PersonalAccessTokenAuthenticator.PAT_ID_CLAIM, TOKEN_ID.toString())
                .build();
    }

    private static void authenticatePat() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(patJwt(), null));
    }

    private static MockHttpServletRequest postWorkflows(byte[] body) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/workflows");
        req.setContentType("application/json");
        req.setContent(body);
        req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/workflows");
        return req;
    }

    @Test
    void shouldNotFilterWhenUnauthenticatedOrGetOrNonPat() {
        ApiTokenCallFilter filter = defaultFilter();
        MockHttpServletRequest post = postWorkflows(new byte[0]);
        assertThat(filter.shouldNotFilter(post)).isTrue();

        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("plain-user", null));
        assertThat(filter.shouldNotFilter(post)).isTrue();

        authenticatePat();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/api/v1/workflows"))).isTrue();
        assertThat(filter.shouldNotFilter(post)).isFalse();
    }

    @Test
    void unkeyedWriteRecordsOkCall() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows("{\"name\":\"a\"}".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse res = new MockHttpServletResponse();

        defaultFilter().doFilterInternal(req, res, new MockFilterChain());

        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        ApiTokenCall recorded = captor.getValue();
        assertThat(recorded.userId()).isEqualTo(USER_ID);
        assertThat(recorded.tokenId()).isEqualTo(TOKEN_ID);
        assertThat(recorded.method()).isEqualTo("POST");
        assertThat(recorded.route()).isEqualTo("/api/v1/workflows");
        assertThat(recorded.outcome()).isEqualTo(Outcome.OK);
        assertThat(recorded.httpStatus()).isEqualTo(200);
        assertThat(recorded.errorCode()).isNull();
        assertThat(recorded.occurredAt()).isEqualTo(NOW);
    }

    @Test
    void errorResponseWithAccessDeniedMapsToPatNotAllowed() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows(new byte[0]);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = (request, response) -> {
            ((PendingCall) request.getAttribute(PendingCall.ATTRIBUTE))
                    .exception(new AccessDeniedException("denied"));
            ((HttpServletResponse) response).setStatus(403);
        };

        defaultFilter().doFilterInternal(req, res, chain);

        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        assertThat(captor.getValue().outcome()).isEqualTo(Outcome.ERROR);
        assertThat(captor.getValue().errorCode()).isEqualTo("pat.notAllowed");
    }

    @Test
    void errorResponseWithOtherExceptionMapsViaAuditErrorCode() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows(new byte[0]);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = (request, response) -> {
            ((PendingCall) request.getAttribute(PendingCall.ATTRIBUTE))
                    .exception(new IllegalArgumentException("bad"));
            ((HttpServletResponse) response).setStatus(400);
        };

        defaultFilter().doFilterInternal(req, res, chain);

        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        assertThat(captor.getValue().outcome()).isEqualTo(Outcome.ERROR);
        assertThat(captor.getValue().httpStatus()).isEqualTo(400);
        assertThat(captor.getValue().errorCode()).isNotBlank();
    }

    @Test
    void chainThrowingReleasesHeldKeyAndRecords500() {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows("{}".getBytes(StandardCharsets.UTF_8));
        req.addHeader(IdempotencyKey.HEADER, "k-throw");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-throw")).thenReturn(Optional.empty());
        when(idempotency.reserve(eq(USER_ID), eq("k-throw"), any(), eq(NOW), any())).thenReturn(true);
        FilterChain chain = (request, response) -> {
            throw new RuntimeException("boom");
        };

        assertThatThrownBy(() -> defaultFilter().doFilterInternal(req, res, chain))
                .isInstanceOf(RuntimeException.class);

        verify(idempotency).release(USER_ID, "k-throw", NOW);
        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        assertThat(captor.getValue().outcome()).isEqualTo(Outcome.ERROR);
        assertThat(captor.getValue().httpStatus()).isEqualTo(500);
    }

    @Test
    void releaseFailureDuringExceptionIsSwallowed() {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows("{}".getBytes(StandardCharsets.UTF_8));
        req.addHeader(IdempotencyKey.HEADER, "k-rel-fail");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-rel-fail")).thenReturn(Optional.empty());
        when(idempotency.reserve(eq(USER_ID), eq("k-rel-fail"), any(), eq(NOW), any())).thenReturn(true);
        doAnswer(inv -> {
            throw new DataAccessResourceFailureException("db down");
        }).when(idempotency).release(any(), any(), any());
        FilterChain chain = (request, response) -> {
            throw new RuntimeException("boom");
        };

        assertThatThrownBy(() -> defaultFilter().doFilterInternal(req, res, chain))
                .isInstanceOf(RuntimeException.class);
        verify(calls).write(any());
    }

    @Test
    void dailyCapBlocksAndReleasesHeldKey() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows("{}".getBytes(StandardCharsets.UTF_8));
        req.addHeader(IdempotencyKey.HEADER, "k-cap");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-cap")).thenReturn(Optional.empty());
        when(idempotency.reserve(eq(USER_ID), eq("k-cap"), any(), eq(NOW), any())).thenReturn(true);
        when(calls.countSince(eq(USER_ID), any())).thenReturn(new DayCounts(10, 0));
        when(resolver.resolveException(eq(req), eq(res), eq(null), any())).thenAnswer(inv -> {
            res.setStatus(429);
            return new ModelAndView();
        });

        filter(10, 0, 1024, 1024).doFilterInternal(req, res, new MockFilterChain());

        verify(idempotency).release(USER_ID, "k-cap", NOW);
        verify(resolver).resolveException(eq(req), eq(res), eq(null), any(ApiTokenDailyLimitException.class));
        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        assertThat(captor.getValue().outcome()).isEqualTo(Outcome.BLOCKED);
        assertThat(captor.getValue().httpStatus()).isEqualTo(429);
    }

    @Test
    void dailyCapDataAccessFailureDoesNotBlockHandler() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows(new byte[0]);
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(calls.countSince(eq(USER_ID), any())).thenThrow(new DataAccessResourceFailureException("db"));

        filter(10, 0, 1024, 1024).doFilterInternal(req, res, new MockFilterChain());

        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        assertThat(captor.getValue().outcome()).isEqualTo(Outcome.OK);
    }

    @Test
    void invalidIdempotencyKeyIsRefused() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows(new byte[0]);
        req.addHeader(IdempotencyKey.HEADER, "   ");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(resolver.resolveException(eq(req), eq(res), eq(null), any())).thenAnswer(inv -> {
            res.setStatus(400);
            return new ModelAndView();
        });

        defaultFilter().doFilterInternal(req, res, new MockFilterChain());

        verify(resolver).resolveException(eq(req), eq(res), eq(null), any(ApiTokenCallProblemException.class));
        verify(calls).write(any());
    }

    @Test
    void unsupportedContentTypeOrOversizedBodyIsRefused() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest multipart = postWorkflows(new byte[0]);
        multipart.setContentType("multipart/form-data");
        multipart.addHeader(IdempotencyKey.HEADER, "k-1");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        defaultFilter().doFilterInternal(multipart, res1, new MockFilterChain());
        verify(resolver).resolveException(eq(multipart), eq(res1), eq(null), any(ApiTokenCallProblemException.class));

        MockHttpServletRequest unknownLengthTooBig = new MockHttpServletRequest("POST", "/api/v1/workflows") {
            @Override
            public long getContentLengthLong() {
                return -1L;
            }
        };
        unknownLengthTooBig.setContentType("application/json");
        unknownLengthTooBig.setContent("12345".getBytes(StandardCharsets.UTF_8));
        unknownLengthTooBig.addHeader(IdempotencyKey.HEADER, "k-2");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter(0, 0, 4, 1024).doFilterInternal(unknownLengthTooBig, res2, new MockFilterChain());
        verify(resolver).resolveException(eq(unknownLengthTooBig), eq(res2), eq(null),
                any(ApiTokenCallProblemException.class));
    }

    @Test
    void replayWritesStoredResponseAndHeader() throws ServletException, IOException {
        authenticatePat();
        byte[] body = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);
        MockHttpServletRequest req = postWorkflows(body);
        req.addHeader(IdempotencyKey.HEADER, "k-replay");
        MockHttpServletResponse res = new MockHttpServletResponse();
        String fp = IdempotencyKey.fingerprint("POST", "/api/v1/workflows", null, body);
        Entry stored = new Entry(new Row(fp, State.DONE, NOW.minusSeconds(10), NOW.plusSeconds(60)),
                201, "application/json", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        when(idempotency.find(USER_ID, "k-replay")).thenReturn(Optional.of(stored));

        defaultFilter().doFilterInternal(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(201);
        assertThat(res.getContentType()).isEqualTo("application/json");
        assertThat(res.getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(res.getContentAsString()).isEqualTo("{\"ok\":true}");
        ArgumentCaptor<ApiTokenCall> captor = ArgumentCaptor.forClass(ApiTokenCall.class);
        verify(calls).write(captor.capture());
        assertThat(captor.getValue().outcome()).isEqualTo(Outcome.REPLAYED);
    }

    @Test
    void replayWithNullBodyAndNullStatusDefaultsTo200Empty() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows(new byte[0]);
        req.addHeader(IdempotencyKey.HEADER, "k-replay-null");
        MockHttpServletResponse res = new MockHttpServletResponse();
        String fp = IdempotencyKey.fingerprint("POST", "/api/v1/workflows", null, new byte[0]);
        Entry stored = new Entry(new Row(fp, State.DONE, NOW.minusSeconds(10), NOW.plusSeconds(60)),
                null, null, null);
        when(idempotency.find(USER_ID, "k-replay-null")).thenReturn(Optional.of(stored));

        defaultFilter().doFilterInternal(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(res.getContentAsByteArray()).isEmpty();
    }

    @Test
    void keyReusedAndInProgressAreRefused() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req1 = postWorkflows("a".getBytes(StandardCharsets.UTF_8));
        req1.addHeader(IdempotencyKey.HEADER, "k-reuse");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-reuse")).thenReturn(Optional.of(
                new Entry(new Row("other-fp", State.DONE, NOW.minusSeconds(5), NOW.plusSeconds(60)),
                        200, "application/json", new byte[0])));
        defaultFilter().doFilterInternal(req1, res1, new MockFilterChain());
        verify(resolver).resolveException(eq(req1), eq(res1), eq(null), any(ApiTokenCallProblemException.class));

        MockHttpServletRequest req2 = postWorkflows("a".getBytes(StandardCharsets.UTF_8));
        req2.addHeader(IdempotencyKey.HEADER, "k-prog");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        String fp = IdempotencyKey.fingerprint("POST", "/api/v1/workflows", null, "a".getBytes(StandardCharsets.UTF_8));
        when(idempotency.find(USER_ID, "k-prog")).thenReturn(Optional.of(
                new Entry(new Row(fp, State.RUNNING, NOW.minusSeconds(5), NOW.plusSeconds(60)),
                        null, null, null)));
        defaultFilter().doFilterInternal(req2, res2, new MockFilterChain());
        verify(resolver).resolveException(eq(req2), eq(res2), eq(null), any(ApiTokenCallProblemException.class));
    }

    @Test
    void proceedStoresStorableResponseAndSwallowsCompleteFailure() throws ServletException, IOException {
        authenticatePat();
        byte[] reqBody = "{\"x\":1}".getBytes(StandardCharsets.UTF_8);
        MockHttpServletRequest req = postWorkflows(reqBody);
        req.addHeader(IdempotencyKey.HEADER, "k-store");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-store")).thenReturn(Optional.empty());
        when(idempotency.reserve(eq(USER_ID), eq("k-store"), any(), eq(NOW), any())).thenReturn(true);
        FilterChain chain = (request, response) -> {
            assertThat(request).isInstanceOf(CachedBodyRequest.class);
            HttpServletResponse httpRes = (HttpServletResponse) response;
            httpRes.setStatus(201);
            httpRes.setContentType("application/json");
            httpRes.getOutputStream().write("{\"id\":9}".getBytes(StandardCharsets.UTF_8));
        };

        defaultFilter().doFilterInternal(req, res, chain);

        verify(idempotency).complete(eq(USER_ID), eq("k-store"), eq(NOW), eq(201), eq("application/json"), any());
        assertThat(res.getContentAsString()).isEqualTo("{\"id\":9}");

        MockHttpServletResponse res2 = new MockHttpServletResponse();
        doAnswer(inv -> {
            throw new DataAccessResourceFailureException("db");
        }).when(idempotency).complete(any(), any(), any(), eq(201), any(), any());
        defaultFilter().doFilterInternal(req, res2, chain);
        assertThat(res2.getContentAsString()).isEqualTo("{\"id\":9}");
    }

    @Test
    void non2xxOrOversizedResponseReleasesKeyInsteadOfStoring() throws ServletException, IOException {
        authenticatePat();
        MockHttpServletRequest req = postWorkflows("{}".getBytes(StandardCharsets.UTF_8));
        req.addHeader(IdempotencyKey.HEADER, "k-rel");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-rel")).thenReturn(Optional.empty());
        when(idempotency.reserve(eq(USER_ID), eq("k-rel"), any(), eq(NOW), any())).thenReturn(true);
        FilterChain chain422 = (request, response) -> ((HttpServletResponse) response).setStatus(422);

        defaultFilter().doFilterInternal(req, res, chain422);

        verify(idempotency).release(USER_ID, "k-rel", NOW);
        verify(idempotency, never()).complete(any(), any(), any(), eq(422), any(), any());

        MockHttpServletResponse resOversize = new MockHttpServletResponse();
        FilterChain chainBig = (request, response) -> {
            HttpServletResponse httpRes = (HttpServletResponse) response;
            httpRes.setStatus(200);
            httpRes.getOutputStream().write("123456".getBytes(StandardCharsets.UTF_8));
        };
        filter(0, 0, 1024, 4).doFilterInternal(req, resOversize, chainBig);
        verify(idempotency, org.mockito.Mockito.times(2)).release(USER_ID, "k-rel", NOW);
    }

    @Test
    void takeOverSucceedsAndExhaustedRetriesThrowInProgress() throws ServletException, IOException {
        authenticatePat();
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String fp = IdempotencyKey.fingerprint("POST", "/api/v1/workflows", null, body);
        Instant old = NOW.minus(Duration.ofMinutes(10));
        Entry stale = new Entry(new Row(fp, State.RUNNING, old, NOW.plus(Duration.ofMinutes(10))), null, null, null);

        MockHttpServletRequest req = postWorkflows(body);
        req.addHeader(IdempotencyKey.HEADER, "k-take");
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-take")).thenReturn(Optional.of(stale));
        when(idempotency.takeOver(eq(USER_ID), eq("k-take"), eq(old), eq(fp), eq(NOW), any())).thenReturn(true);

        defaultFilter().doFilterInternal(req, res, new MockFilterChain());
        verify(idempotency).complete(eq(USER_ID), eq("k-take"), eq(NOW), eq(200), any(), any());

        MockHttpServletRequest reqFail = postWorkflows(body);
        reqFail.addHeader(IdempotencyKey.HEADER, "k-exhaust");
        MockHttpServletResponse resFail = new MockHttpServletResponse();
        when(idempotency.find(USER_ID, "k-exhaust")).thenReturn(Optional.empty());
        when(idempotency.reserve(eq(USER_ID), eq("k-exhaust"), any(), eq(NOW), any())).thenReturn(false);

        defaultFilter().doFilterInternal(reqFail, resFail, new MockFilterChain());
        verify(resolver).resolveException(eq(reqFail), eq(resFail), eq(null), any(ApiTokenCallProblemException.class));
    }
}

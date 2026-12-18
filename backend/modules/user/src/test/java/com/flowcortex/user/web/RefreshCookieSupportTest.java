package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.AuthSession;
import com.flowcortex.user.api.SessionOutcome;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RefreshCookieSupportTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");
    private final RefreshCookieSupport support = new RefreshCookieSupport(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void attachAndClearRefreshCookieForMemberAndAdmin() {
        AuthSession persistent = new AuthSession("access", 900, "rt-1", NOW.plusSeconds(3600), true);
        MockHttpServletRequest memberReq = new MockHttpServletRequest();
        MockHttpServletResponse memberRes = new MockHttpServletResponse();
        support.attachRefreshCookie(memberReq, memberRes, persistent);
        String header = memberRes.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).contains("refresh_token=rt-1").contains("Max-Age=3600").contains("HttpOnly")
                .contains("Secure").contains("Path=/api/v1/auth");

        AuthSession sessionOnly = new AuthSession("access", 900, "rt-2", NOW.minusSeconds(10), false);
        MockHttpServletRequest adminReq = new MockHttpServletRequest();
        adminReq.addHeader(RefreshCookieSupport.CLIENT_HEADER, "admin");
        MockHttpServletResponse adminRes = new MockHttpServletResponse();
        support.attachRefreshCookie(adminReq, adminRes, sessionOnly);
        String adminHeader = adminRes.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(adminHeader).contains("refresh_token_admin=rt-2").doesNotContain("Max-Age");

        AuthSession expiredPersistent = new AuthSession("access", 900, "rt-3", NOW.minusSeconds(10), true);
        MockHttpServletResponse expiredRes = new MockHttpServletResponse();
        support.attachRefreshCookie(memberReq, expiredRes, expiredPersistent);
        assertThat(expiredRes.getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");

        MockHttpServletResponse clearMember = new MockHttpServletResponse();
        support.clearRefreshCookie(memberReq, clearMember);
        assertThat(clearMember.getHeader(HttpHeaders.SET_COOKIE)).contains("refresh_token=;").contains("Max-Age=0");

        MockHttpServletResponse clearAdmin = new MockHttpServletResponse();
        support.clearRefreshCookie(adminReq, clearAdmin);
        assertThat(clearAdmin.getHeader(HttpHeaders.SET_COOKIE)).contains("refresh_token_admin=;")
                .contains("Max-Age=0");
    }

    @Test
    void readRefreshCookieAndChallengeCookieLifecycle() {
        MockHttpServletRequest emptyReq = new MockHttpServletRequest();
        assertThat(support.readRefreshCookie(emptyReq)).isNull();
        assertThat(support.readChallengeCookie(emptyReq)).isNull();

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setCookies(new Cookie("other", "x"), new Cookie(RefreshCookieSupport.MEMBER_COOKIE, "rt-val"),
                new Cookie(RefreshCookieSupport.MEMBER_CHALLENGE_COOKIE, "ch-val"));
        assertThat(support.readRefreshCookie(req)).isEqualTo("rt-val");
        assertThat(support.readChallengeCookie(req)).isEqualTo("ch-val");

        MockHttpServletRequest adminReq = new MockHttpServletRequest();
        adminReq.addHeader(RefreshCookieSupport.CLIENT_HEADER, "admin");
        adminReq.setCookies(new Cookie(RefreshCookieSupport.ADMIN_COOKIE, "admin-rt"),
                new Cookie(RefreshCookieSupport.ADMIN_CHALLENGE_COOKIE, "admin-ch"));
        assertThat(support.readRefreshCookie(adminReq)).isEqualTo("admin-rt");
        assertThat(support.readChallengeCookie(adminReq)).isEqualTo("admin-ch");

        SessionOutcome.Challenged challenge = new SessionOutcome.Challenged("ch-raw", Duration.ofMinutes(5));
        MockHttpServletResponse chRes = new MockHttpServletResponse();
        support.attachChallengeCookie(req, chRes, challenge);
        List<String> headers = chRes.getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(headers).singleElement().asString().contains("totp_challenge=ch-raw")
                .contains("SameSite=Strict").contains("Path=/api/v1/auth/login/totp").contains("Max-Age=300");

        MockHttpServletResponse clearChRes = new MockHttpServletResponse();
        support.clearChallengeCookie(adminReq, clearChRes);
        assertThat(clearChRes.getHeader(HttpHeaders.SET_COOKIE)).contains("totp_challenge_admin=;")
                .contains("Max-Age=0");
    }
}

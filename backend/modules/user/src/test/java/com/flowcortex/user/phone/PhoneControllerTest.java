package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.phone.PhoneController.ChangeStartRequest;
import com.flowcortex.user.phone.PhoneController.PhoneResponse;
import com.flowcortex.user.phone.PhoneController.SendCodeRequest;
import com.flowcortex.user.phone.PhoneController.SendCodeResponse;
import com.flowcortex.user.phone.PhoneController.VerifyCodeRequest;
import com.flowcortex.user.phone.PhoneVerificationService.PhoneStatus;
import com.flowcortex.user.phone.PhoneVerificationService.SentCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class PhoneControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-16T08:00:00Z");

    private final PhoneVerificationService service = mock(PhoneVerificationService.class);
    private final PhoneChangeService changes = mock(PhoneChangeService.class);
    private final PhoneController controller = new PhoneController(service, changes);

    private static Jwt jwtFor(UUID userId) {
        return Jwt.withTokenValue("tok").header("alg", "none").subject(userId.toString()).build();
    }

    @Test
    void currentReturnsPhoneStatus() {
        UUID userId = UUID.randomUUID();
        when(service.current(userId)).thenReturn(new PhoneStatus("+84912345678", true, "+84 9•• ••• 678", null));

        ResponseEntity<PhoneResponse> response = controller.current(jwtFor(userId));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().phone()).isEqualTo("+84912345678");
        assertThat(response.getBody().verified()).isTrue();
    }

    @Test
    void sendCodeDelegatesAndReturnsMaskedResponse() {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.1");
        when(service.sendCode(userId, "0912345678", "198.51.100.1"))
                .thenReturn(new SentCode("+84 9•• ••• 678", 60, NOW.plusSeconds(300)));

        ResponseEntity<SendCodeResponse> response =
                controller.sendCode(jwtFor(userId), new SendCodeRequest("0912345678"), req);

        assertThat(response.getBody().maskedPhone()).isEqualTo("+84 9•• ••• 678");
        assertThat(response.getBody().resendAfterSeconds()).isEqualTo(60);
    }

    @Test
    void verifyDelegatesAndReturnsUpdatedStatus() {
        UUID userId = UUID.randomUUID();
        when(service.current(userId)).thenReturn(new PhoneStatus("+84912345678", true, "+84 9•• ••• 678", null));

        ResponseEntity<PhoneResponse> response = controller.verify(jwtFor(userId), new VerifyCodeRequest("123456"));

        verify(service).verify(userId, "123456");
        assertThat(response.getBody().verified()).isTrue();
    }

    @Test
    void changeStartVerifyAndCancelDelegateAndTruncateLongUserAgent() {
        UUID userId = UUID.randomUUID();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.2");
        String longUa = "A".repeat(600);
        req.addHeader(HttpHeaders.USER_AGENT, longUa);

        when(changes.start(userId, "0987654321", "proof", "198.51.100.2"))
                .thenReturn(new SentCode("+84 9•• ••• 321", 60, NOW.plusSeconds(300)));
        ResponseEntity<SendCodeResponse> startResp =
                controller.changeStart(jwtFor(userId), new ChangeStartRequest("0987654321", "proof"), req);
        assertThat(startResp.getBody().maskedPhone()).isEqualTo("+84 9•• ••• 321");

        when(service.current(userId))
                .thenReturn(new PhoneStatus("+84987654321", true, "+84 9•• ••• 321", NOW.plusSeconds(86400)));
        ResponseEntity<PhoneResponse> verifyResp =
                controller.changeVerify(jwtFor(userId), new VerifyCodeRequest("654321"), req);
        verify(changes).verify(userId, "654321", "198.51.100.2", "A".repeat(512));
        assertThat(verifyResp.getBody().phone()).isEqualTo("+84987654321");

        MockHttpServletRequest shortUaReq = new MockHttpServletRequest();
        shortUaReq.setRemoteAddr("198.51.100.4");
        shortUaReq.addHeader(HttpHeaders.USER_AGENT, "Mozilla/5.0");
        controller.changeCancel(jwtFor(userId), shortUaReq);
        verify(changes).cancel(userId, "198.51.100.4", "Mozilla/5.0");

        MockHttpServletRequest noUaReq = new MockHttpServletRequest();
        noUaReq.setRemoteAddr("198.51.100.3");
        controller.changeCancel(jwtFor(userId), noUaReq);
        verify(changes).cancel(userId, "198.51.100.3", null);
    }
}

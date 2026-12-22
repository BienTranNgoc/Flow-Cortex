package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.user.accountdeletion.AccountDeletionController.AccountDeletionAccepted;
import com.flowcortex.user.accountdeletion.AccountDeletionController.AccountDeletionCancelled;
import com.flowcortex.user.accountdeletion.AccountDeletionController.AccountDeletionRequestBody;
import com.flowcortex.user.accountdeletion.AccountDeletionController.AccountDeletionStatus;
import com.flowcortex.user.accountdeletion.AccountDeletionController.DeletionEligibilityView;
import com.flowcortex.user.accountdeletion.AccountDeletionService.Accepted;
import com.flowcortex.user.accountdeletion.AccountDeletionService.Status;
import com.flowcortex.user.accountdeletion.DeletionEligibility.Eligibility;
import com.flowcortex.user.accountdeletion.DeletionEligibility.Reason;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class AccountDeletionControllerTest {

    private final AccountDeletionService service = mock(AccountDeletionService.class);
    private final AccountDeletionController controller = new AccountDeletionController(service);
    private final UUID userId = UUID.randomUUID();
    private final Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").subject(userId.toString()).build();

    @Test
    void statusReturnsServiceStatus() {
        Instant req = Instant.parse("2026-01-01T00:00:00Z");
        Instant sched = Instant.parse("2026-01-31T00:00:00Z");
        when(service.status(userId)).thenReturn(new Status(true, 30, AccountDeletionState.PENDING, req, sched));

        ResponseEntity<AccountDeletionStatus> res = controller.status(jwt);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isEqualTo(new AccountDeletionStatus(true, 30, AccountDeletionState.PENDING, req, sched));
    }

    @Test
    void eligibilityMapsReasons() {
        when(service.eligibility(userId))
                .thenReturn(new Eligibility(false, List.of(new Reason("open_order", "Has open order"))));

        ResponseEntity<DeletionEligibilityView> res = controller.eligibility(jwt);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody().eligible()).isFalse();
        assertThat(res.getBody().reasons()).hasSize(1);
        assertThat(res.getBody().reasons().get(0).key()).isEqualTo("open_order");
    }

    @Test
    void requestTruncatesLongUserAgentAndReturnsAccepted() {
        UUID reqId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        Instant sched = Instant.parse("2026-01-31T00:00:00Z");
        String longAgent = "A".repeat(600);
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("10.0.0.1");
        when(req.getHeader(HttpHeaders.USER_AGENT)).thenReturn(longAgent);
        when(service.request(userId, "proof-1", "10.0.0.1", "A".repeat(512)))
                .thenReturn(new Accepted(reqId, AccountDeletionState.PENDING, now, sched));

        ResponseEntity<AccountDeletionAccepted> res = controller.request(jwt, new AccountDeletionRequestBody("proof-1"), req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(res.getBody()).isEqualTo(new AccountDeletionAccepted(reqId, AccountDeletionState.PENDING, now, sched));
    }

    @Test
    void cancelHandlesNullUserAgent() {
        Instant cancelledAt = Instant.parse("2026-01-02T00:00:00Z");
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("10.0.0.2");
        when(req.getHeader(HttpHeaders.USER_AGENT)).thenReturn(null);
        when(service.cancel(userId, "10.0.0.2", null)).thenReturn(cancelledAt);

        ResponseEntity<AccountDeletionCancelled> res = controller.cancel(jwt, req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isEqualTo(new AccountDeletionCancelled("CANCELLED", cancelledAt));
    }
}

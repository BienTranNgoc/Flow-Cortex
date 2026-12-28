package com.flowcortex.credit.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.application.CreditAdjustments;
import com.flowcortex.credit.application.CreditLedgerPages;
import com.flowcortex.credit.domain.CreditAdjustment;
import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class AdminCreditsControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    private final CreditAccounts creditAccounts = mock(CreditAccounts.class);
    private final CreditLedgerPages ledger = mock(CreditLedgerPages.class);
    private final CreditAdjustments adjustments = mock(CreditAdjustments.class);
    private final UserService userService = mock(UserService.class);
    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final AdminCreditsController controller =
            new AdminCreditsController(creditAccounts, ledger, adjustments, userService, userDirectory);

    private final UUID adminId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        when(jwt.getSubject()).thenReturn(adminId.toString());
        when(creditAccounts.enabled()).thenReturn(true);
    }

    private UserView member(Instant emailConfirmedAt) {
        return new UserView(memberId, adminId, "member@example.com", "Member", "MEMBER", "Member", "ACTIVE",
                NOW, NOW, "member1", "ACTIVE", emailConfirmedAt, null, List.of("PASSWORD"), false, false, false);
    }

    @Test
    void walletAnswers503WhenCreditsDisabledAndReturnsWalletWhenEnabled() {
        when(creditAccounts.enabled()).thenReturn(false);

        assertThatThrownBy(() -> controller.wallet(jwt, memberId))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        when(creditAccounts.enabled()).thenReturn(true);
        when(userService.getUser(adminId, memberId)).thenReturn(member(NOW));
        when(creditAccounts.balance(memberId)).thenReturn(350L);
        when(creditAccounts.granted(memberId)).thenReturn(500L);
        when(adjustments.limit()).thenReturn(10_000L);

        AdminCreditsController.MemberCredits wallet = controller.wallet(jwt, memberId);

        assertThat(wallet).isEqualTo(new AdminCreditsController.MemberCredits(350L, 500L, 10_000L));
    }

    @Test
    void ledgerResolvesActorEmailsForAdjustmentsAndLeavesNonAdjustmentsNull() {
        UUID actorId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        LedgerLine adjustmentLine = new LedgerLine(UUID.randomUUID(), LedgerEntryType.ADJUSTMENT, 50L, null,
                NOW, "Goodwill", actorId);
        LedgerLine chargeLine = new LedgerLine(UUID.randomUUID(), LedgerEntryType.CHARGE, -10L, runId,
                NOW.minusSeconds(60), null, null);

        when(userService.getUser(adminId, memberId)).thenReturn(member(NOW));
        when(ledger.page(memberId, new CreditLedgerPages.Query(LedgerEntryType.ADJUSTMENT, NOW.minusSeconds(300),
                NOW, "cur-1", 25)))
                .thenReturn(new CreditLedgerPages.Page(List.of(adjustmentLine, chargeLine), "cur-2"));
        when(userDirectory.findEmailsByIds(Set.of(actorId))).thenReturn(Map.of(actorId, "admin@example.com"));

        AdminCreditsController.MemberCreditLedgerPage page = controller.ledger(
                jwt, memberId, LedgerEntryType.ADJUSTMENT, NOW.minusSeconds(300), NOW, "cur-1", 25);

        assertThat(page.nextCursor()).isEqualTo("cur-2");
        assertThat(page.items()).containsExactly(
                new AdminCreditsController.MemberCreditLedgerItem(adjustmentLine.id(), LedgerEntryType.ADJUSTMENT,
                        50L, null, NOW, "Goodwill", "admin@example.com"),
                new AdminCreditsController.MemberCreditLedgerItem(chargeLine.id(), LedgerEntryType.CHARGE,
                        -10L, runId, NOW.minusSeconds(60), null, null));
    }

    @Test
    void adjustRejectsUnconfirmedMemberAndAppliesConfirmedMemberAdjustment() {
        UUID key = UUID.randomUUID();
        AdminCreditsController.CreditAdjustmentRequest req =
                new AdminCreditsController.CreditAdjustmentRequest(100L, "Support bonus", key, "proof-1");

        when(userService.getUser(adminId, memberId)).thenReturn(member(null));

        assertThatThrownBy(() -> controller.adjust(jwt, memberId, req))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("CREDIT_ADJUSTMENT_UNCONFIRMED"));
        verifyNoInteractions(adjustments);

        when(userService.getUser(adminId, memberId)).thenReturn(member(NOW));
        UUID adjId = UUID.randomUUID();
        when(adjustments.adjust(adminId, memberId, 100L, "Support bonus", key, "proof-1"))
                .thenReturn(new CreditAdjustment(adjId, memberId, adminId, 100L, "Support bonus", key, NOW));
        when(creditAccounts.balance(memberId)).thenReturn(600L);

        AdminCreditsController.CreditAdjustmentResult result = controller.adjust(jwt, memberId, req);

        assertThat(result).isEqualTo(new AdminCreditsController.CreditAdjustmentResult(adjId, 100L, 600L, NOW));
        verify(adjustments).adjust(adminId, memberId, 100L, "Support bonus", key, "proof-1");
    }
}

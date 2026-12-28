package com.flowcortex.credit.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.application.CreditLedgerPages;
import com.flowcortex.credit.application.PlanCredits;
import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Expiry;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Wallet;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class CreditsControllerTest {

    private final CreditAccounts creditAccounts = mock(CreditAccounts.class);
    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final CreditLedgerPages ledger = mock(CreditLedgerPages.class);
    private final PlanCredits planCredits = mock(PlanCredits.class);
    private final CreditsController controller =
            new CreditsController(creditAccounts, ledger, planCredits, userDirectory);
    private final UUID userId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void theBalanceEndpointAnswers503WhileCreditsAreSwitchedOff() {
        when(creditAccounts.enabled()).thenReturn(false);

        assertThatThrownBy(() -> controller.balance(jwt))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void aTokenWhoseUserIsGoneIsNotFound() {
        when(creditAccounts.enabled()).thenReturn(true);
        when(jwt.getSubject()).thenReturn(userId.toString());
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.balance(jwt)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void returnsBalanceAndGrantedForAuthenticatedUser() {
        when(creditAccounts.enabled()).thenReturn(true);
        when(jwt.getSubject()).thenReturn(userId.toString());
        CurrentUser user = new CurrentUser(userId, userId, "a@b.com", "Alice", "MEMBER", "ACTIVE", true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(planCredits.wallet(userId)).thenReturn(new Wallet(120L, 80L));
        when(creditAccounts.granted(userId)).thenReturn(500L);

        var response = controller.balance(jwt);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(new CreditsController.BalanceResponse(120L, 500L, 80L, null));

        UUID period = UUID.randomUUID();
        when(planCredits.lastExpiry(userId)).thenReturn(Optional.of(new Expiry(period, 8_000L)));

        assertThat(controller.balance(jwt).getBody().lastPlanExpiry())
                .isEqualTo(new CreditsController.PlanExpiry(period, 8_000L));
    }

    @Test
    void theLedgerIsTheCallersOwnAndAnswers503WhileCreditsAreSwitchedOff() {
        when(creditAccounts.enabled()).thenReturn(false);
        assertThatThrownBy(() -> controller.ledger(jwt, null, null, null, null, 50))
                .isInstanceOf(ResponseStatusException.class);

        when(creditAccounts.enabled()).thenReturn(true);
        when(jwt.getSubject()).thenReturn(userId.toString());
        when(userDirectory.findById(userId)).thenReturn(Optional.of(
                new CurrentUser(userId, userId, "a@b.com", "Alice", "MEMBER", "ACTIVE", true, false)));
        LedgerLine line = new LedgerLine(UUID.randomUUID(), LedgerEntryType.ADJUSTMENT, -5, null,
                Instant.parse("2026-12-23T00:00:00Z"), "staff only", UUID.randomUUID());
        when(ledger.page(userId, new CreditLedgerPages.Query(null, null, null, null, 50)))
                .thenReturn(new CreditLedgerPages.Page(List.of(line), "next"));

        var page = controller.ledger(jwt, null, null, null, null, 50);

        assertThat(page).isEqualTo(new CreditsController.CreditLedgerPage(List.of(new CreditsController.CreditLedgerItem(
                line.id(), LedgerEntryType.ADJUSTMENT, -5, null, line.createdAt())), "next"));
    }
}

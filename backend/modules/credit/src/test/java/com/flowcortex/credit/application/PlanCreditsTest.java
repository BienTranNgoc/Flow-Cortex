package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.credit.infrastructure.PlanCreditRepository;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Grant;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Wallet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlanCreditsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    private final PlanCreditRepository plans = mock(PlanCreditRepository.class);
    private final StartedPlans periods = mock(StartedPlans.class);
    private final PlanCredits service = new PlanCredits(plans, periods, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID userId = UUID.randomUUID();

    @Test
    void duplicatePaymentMarksCreditedWithoutRegranting() {
        UUID paymentId = UUID.randomUUID();
        when(plans.lockWallet(userId)).thenReturn(new Wallet(500L, 500L));
        when(plans.findGrant(userId, paymentId)).thenReturn(Optional.of(new Grant(500L, 0L)));

        service.grant(paymentId, userId, 500L, null);

        verify(plans, never()).grant(any(), any(), anyLong(), anyLong(), anyLong(), any());
        verify(periods).markCredited(paymentId, NOW);
    }

    @Test
    void upgradeWaitsWhenPreviousPaymentCreditsHaveNotArrivedYet() {
        UUID paymentId = UUID.randomUUID();
        UUID previousPaymentId = UUID.randomUUID();
        when(plans.lockWallet(userId)).thenReturn(new Wallet(100L, 100L));
        when(plans.findGrant(userId, paymentId)).thenReturn(Optional.empty());
        when(plans.findGrant(userId, previousPaymentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.grant(paymentId, userId, 500L, previousPaymentId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(previousPaymentId.toString());

        verify(plans, never()).grant(any(), any(), anyLong(), anyLong(), anyLong(), any());
        verify(periods, never()).markCredited(any(), any());
    }

    @Test
    void freshPlanGrantExpiresPriorPlanBalanceWithoutCarryover() {
        UUID paymentId = UUID.randomUUID();
        when(plans.lockWallet(userId)).thenReturn(new Wallet(300L, 120L));
        when(plans.findGrant(userId, paymentId)).thenReturn(Optional.empty());

        service.grant(paymentId, userId, 500L, null);

        verify(plans).grant(paymentId, userId, 500L, 0L, 120L, NOW);
        verify(periods).markCredited(paymentId, NOW);
    }

    @Test
    void upgradeCarriesOverUpToNewPlanCreditsAndExpiresRemainder() {
        UUID paymentId = UUID.randomUUID();
        UUID previousPaymentId = UUID.randomUUID();
        when(plans.lockWallet(userId)).thenReturn(new Wallet(900L, 700L));
        when(plans.findGrant(userId, paymentId)).thenReturn(Optional.empty());
        when(plans.findGrant(userId, previousPaymentId)).thenReturn(Optional.of(new Grant(800L, 0L)));

        service.grant(paymentId, userId, 500L, previousPaymentId);

        verify(plans).grant(paymentId, userId, 500L, 500L, 200L, NOW);
        verify(periods).markCredited(paymentId, NOW);
    }

    @Test
    void walletAndGrantOfDelegateToRepository() {
        UUID paymentId = UUID.randomUUID();
        Wallet expectedWallet = new Wallet(450L, 200L);
        Grant expectedGrant = new Grant(200L, 50L);
        when(plans.wallet(userId)).thenReturn(expectedWallet);
        when(plans.findGrant(userId, paymentId)).thenReturn(Optional.of(expectedGrant));

        assertThat(service.wallet(userId)).isEqualTo(expectedWallet);
        assertThat(service.grantOf(userId, paymentId)).contains(expectedGrant);
    }
}

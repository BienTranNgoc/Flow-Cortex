package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.api.StartedPlans;
import com.flowcortex.billing.api.StartedPlans.StartedPlan;
import com.flowcortex.credit.infrastructure.PlanCreditRepository;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Expiry;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Grant;
import com.flowcortex.credit.infrastructure.PlanCreditRepository.Wallet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class PlanCreditsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final PlanCreditRepository plans = mock(PlanCreditRepository.class);
    private final StartedPlans periods = mock(StartedPlans.class);
    private final PlanCredits credits = new PlanCredits(plans, periods, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID member = UUID.randomUUID();

    @Test
    void aPeriodWaitsForTheOneItEndedEvenWhenASkipPutItsStartFirst() {
        UUID first = UUID.randomUUID();
        UUID upgrade = UUID.randomUUID();
        when(periods.uncreditedOf(member, NOW)).thenReturn(List.of(
                new StartedPlan(upgrade, member, 350_000, first, false),
                new StartedPlan(first, member, 140_000, null, false)));
        when(plans.lockWallet(member)).thenReturn(new Wallet(0, 0));
        when(plans.wallet(member)).thenReturn(new Wallet(0, 0));
        when(plans.findGrant(member, first)).thenReturn(Optional.empty(), Optional.of(new Grant(140_000, 0, 0)));

        credits.catchUp(member, NOW);

        InOrder order = inOrder(plans);
        order.verify(plans).grant(first, member, 140_000, 0, 0, NOW);
        order.verify(plans).grant(upgrade, member, 350_000, 0, 0, NOW);
    }

    @Test
    void theWholePlanPartIsRemovedOnlyWithoutAPlan() {
        UUID ended = UUID.randomUUID();
        when(plans.wallet(member)).thenReturn(new Wallet(18_000, 8_000));
        when(periods.newestEndedPeriod(member, NOW)).thenReturn(Optional.of(ended));
        when(periods.withoutPlan(List.of(member), NOW)).thenReturn(Set.of());

        credits.catchUp(member, NOW);

        verify(plans, never()).expire(any(), any(), anyLong(), any());

        when(periods.withoutPlan(List.of(member), NOW)).thenReturn(Set.of(member));

        credits.catchUp(member, NOW);

        verify(plans).expire(member, ended, 8_000, NOW);
    }

    @Test
    void theLaterOfTheCallersTimeAndThisClockIsUsed() {
        when(plans.wallet(member)).thenReturn(new Wallet(0, 0));
        Instant ahead = NOW.plusSeconds(3);

        assertThat(credits.catchUp(member, ahead)).isEmpty();
        credits.catchUp(member, NOW.minusSeconds(3));

        verify(periods).uncreditedOf(member, ahead);
        verify(periods).uncreditedOf(member, NOW);
    }

    @Test
    void duplicatePaymentMarksCreditedWithoutRegranting() {
        UUID paymentId = UUID.randomUUID();
        when(plans.lockWallet(member)).thenReturn(new Wallet(500L, 500L));
        when(plans.findGrant(member, paymentId)).thenReturn(Optional.of(new Grant(500L, 0L, 0L)));

        credits.grant(paymentId, member, 500L, null);

        verify(plans, never()).grant(any(), any(), anyLong(), anyLong(), anyLong(), any());
        verify(periods).markCredited(paymentId, NOW);
    }

    @Test
    void upgradeWaitsWhenPreviousPaymentCreditsHaveNotArrivedYet() {
        UUID paymentId = UUID.randomUUID();
        UUID previousPaymentId = UUID.randomUUID();
        when(plans.lockWallet(member)).thenReturn(new Wallet(100L, 100L));
        when(plans.findGrant(member, paymentId)).thenReturn(Optional.empty());
        when(plans.findGrant(member, previousPaymentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> credits.grant(paymentId, member, 500L, previousPaymentId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(previousPaymentId.toString());

        verify(plans, never()).grant(any(), any(), anyLong(), anyLong(), anyLong(), any());
        verify(periods, never()).markCredited(any(), any());
    }

    @Test
    void freshPlanGrantExpiresPriorPlanBalanceWithoutCarryover() {
        UUID paymentId = UUID.randomUUID();
        when(plans.lockWallet(member)).thenReturn(new Wallet(300L, 120L));
        when(plans.findGrant(member, paymentId)).thenReturn(Optional.empty());

        credits.grant(paymentId, member, 500L, null);

        verify(plans).grant(paymentId, member, 500L, 0L, 120L, NOW);
        verify(periods).markCredited(paymentId, NOW);
    }

    @Test
    void upgradeCarriesOverUpToNewPlanCreditsAndExpiresRemainder() {
        UUID paymentId = UUID.randomUUID();
        UUID previousPaymentId = UUID.randomUUID();
        when(plans.lockWallet(member)).thenReturn(new Wallet(900L, 700L));
        when(plans.findGrant(member, paymentId)).thenReturn(Optional.empty());
        when(plans.findGrant(member, previousPaymentId)).thenReturn(Optional.of(new Grant(800L, 0L, 0L)));

        credits.grant(paymentId, member, 500L, previousPaymentId);

        verify(plans).grant(paymentId, member, 500L, 500L, 200L, NOW);
        verify(periods).markCredited(paymentId, NOW);
    }

    @Test
    void lastExpiryFollowsTheNewestEndedPeriod() {
        UUID period = UUID.randomUUID();
        Expiry expiry = new Expiry(period, 8000);
        when(periods.newestEndedPeriod(member, NOW)).thenReturn(Optional.empty(), Optional.of(period));
        when(plans.expiryOf(member, period)).thenReturn(Optional.of(expiry));

        assertThat(credits.lastExpiry(member)).isEmpty();
        verify(plans, never()).expiryOf(any(), any());
        assertThat(credits.lastExpiry(member)).contains(expiry);
    }

    @Test
    void walletsWithPlanCreditRespectCursorAndLimit() {
        UUID after = UUID.randomUUID();
        when(plans.withPlanCredit(after, 1)).thenReturn(List.of(member));

        assertThat(credits.withPlanCredit(after, 1)).containsExactly(member);
    }

    @Test
    void walletAndGrantOfDelegateToRepository() {
        UUID paymentId = UUID.randomUUID();
        Wallet expectedWallet = new Wallet(450L, 200L);
        Grant expectedGrant = new Grant(200L, 50L, 0L);
        when(plans.wallet(member)).thenReturn(expectedWallet);
        when(plans.findGrant(member, paymentId)).thenReturn(Optional.of(expectedGrant));

        assertThat(credits.wallet(member)).isEqualTo(expectedWallet);
        assertThat(credits.grantOf(member, paymentId)).contains(expectedGrant);
    }
}

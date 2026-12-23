package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditReservation;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.credit.api.ReservationStatus;
import com.flowcortex.credit.infrastructure.CreditReservationRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreditReservationsImplTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private final CreditReservationRepository repository = mock(CreditReservationRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final UUID userId = UUID.randomUUID();
    private final UUID sourceId = UUID.randomUUID();
    private final UUID scopeId = UUID.randomUUID();
    private final UUID reservationId = UUID.randomUUID();

    private CreditReservationsImpl service(boolean enabled) {
        return new CreditReservationsImpl(new CreditProperties(enabled, 10_000), repository, clock);
    }

    @Test
    void reserveValidatesArguments() {
        CreditReservationsImpl svc = service(true);

        assertThatThrownBy(() -> svc.reserve(null, "teammate_turn", sourceId, scopeId, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.reserve(userId, null, sourceId, scopeId, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.reserve(userId, "   ", sourceId, scopeId, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.reserve(userId, "teammate_turn", null, scopeId, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.reserve(userId, "teammate_turn", sourceId, scopeId, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.reserve(userId, "teammate_turn", sourceId, scopeId, -5))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void reserveBypassesDbWhenDisabled() {
        CreditReservation res = service(false).reserve(userId, "teammate_turn", sourceId, scopeId, 50);

        assertThat(res.id()).isNotNull();
        assertThat(res.userId()).isEqualTo(userId);
        assertThat(res.sourceKind()).isEqualTo("teammate_turn");
        assertThat(res.sourceId()).isEqualTo(sourceId);
        assertThat(res.scopeId()).isEqualTo(scopeId);
        assertThat(res.reservedAmount()).isZero();
        assertThat(res.settledAmount()).isEqualTo(0L);
        assertThat(res.status()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(res.createdAt()).isEqualTo(NOW);
        verifyNoInteractions(repository);
    }

    @Test
    void reserveReturnsCreatedReservationWhenSufficientBalance() {
        CreditReservation expected = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, null,
                ReservationStatus.RESERVED, NOW, NOW);
        when(repository.reserveAtomic(any(), eq(userId), eq("teammate_turn"), eq(sourceId), eq(scopeId), eq(50L),
                eq(NOW))).thenReturn(Optional.of(expected));

        CreditReservation actual = service(true).reserve(userId, "teammate_turn", sourceId, scopeId, 50);

        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void reserveThrowsInsufficientCreditsWhenAtomicDebitFails() {
        when(repository.reserveAtomic(any(), eq(userId), eq("teammate_turn"), eq(sourceId), eq(scopeId), eq(50L),
                eq(NOW))).thenReturn(Optional.empty());
        when(repository.walletBalance(userId)).thenReturn(12L);

        assertThatThrownBy(() -> service(true).reserve(userId, "teammate_turn", sourceId, scopeId, 50))
                .isInstanceOf(InsufficientCreditsException.class)
                .satisfies(ex -> {
                    InsufficientCreditsException ice = (InsufficientCreditsException) ex;
                    assertThat(ice.balance()).isEqualTo(12L);
                    assertThat(ice.required()).isEqualTo(50L);
                });
    }

    @Test
    void settleValidatesArguments() {
        CreditReservationsImpl svc = service(true);

        assertThatThrownBy(() -> svc.settle(null, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.settle(reservationId, -1)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void settleReturnsNoOpWhenDisabledAndRowMissing() {
        when(repository.findById(reservationId)).thenReturn(Optional.empty());

        CreditReservation res = service(false).settle(reservationId, 10);

        assertThat(res.id()).isEqualTo(reservationId);
        assertThat(res.status()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(res.reservedAmount()).isZero();
        assertThat(res.settledAmount()).isEqualTo(0L);
    }

    @Test
    void settleThrowsWhenUnknown() {
        when(repository.findByIdForUpdate(reservationId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true).settle(reservationId, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown reservation");
    }

    @Test
    void settleIsIdempotentWhenAlreadySettledOrReleased() {
        CreditReservation settled = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, 20L,
                ReservationStatus.SETTLED, NOW, NOW);
        when(repository.findByIdForUpdate(reservationId)).thenReturn(Optional.of(settled));

        CreditReservation actual = service(true).settle(reservationId, 999);

        assertThat(actual).isEqualTo(settled);
        verify(repository, never()).settleLocked(any(), eq(999L), any(), any());
    }

    @Test
    void settleRejectsActualExceedingReserved() {
        CreditReservation reserved = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, null,
                ReservationStatus.RESERVED, NOW, NOW);
        when(repository.findByIdForUpdate(reservationId)).thenReturn(Optional.of(reserved));

        assertThatThrownBy(() -> service(true).settle(reservationId, 51))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds");
        verify(repository, never()).settleLocked(any(), eq(51L), any(), any());
    }

    @Test
    void releaseValidatesAndHandlesDisabledUnknownAndIdempotency() {
        assertThatThrownBy(() -> service(true).release(null)).isInstanceOf(IllegalArgumentException.class);

        when(repository.findById(reservationId)).thenReturn(Optional.empty());
        CreditReservation noop = service(false).release(reservationId);
        assertThat(noop.status()).isEqualTo(ReservationStatus.RELEASED);

        when(repository.findByIdForUpdate(reservationId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service(true).release(reservationId))
                .isInstanceOf(IllegalArgumentException.class);

        CreditReservation alreadySettled = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, 20L,
                ReservationStatus.SETTLED, NOW, NOW);
        when(repository.findByIdForUpdate(reservationId)).thenReturn(Optional.of(alreadySettled));
        assertThat(service(true).release(reservationId)).isEqualTo(alreadySettled);
        verify(repository, never()).releaseLocked(any(), any());
    }

    @Test
    void spentSinceValidatesAndDelegates() {
        CreditReservationsImpl svc = service(true);

        assertThatThrownBy(() -> svc.spentSince(userId, null, scopeId, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.spentSince(userId, " ", scopeId, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> svc.spentSince(userId, "teammate_turn", scopeId, null))
                .isInstanceOf(IllegalArgumentException.class);

        when(repository.spentSince(userId, "teammate_turn", null, NOW)).thenReturn(42L);
        assertThat(svc.spentSince(userId, "teammate_turn", null, NOW)).isEqualTo(42L);
    }

    @Test
    void settleAndReleaseDelegateLockedUpdatesWhenReservedAndReturnExistingWhenDisabled() {
        CreditReservation reserved = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, null,
                ReservationStatus.RESERVED, NOW, NOW);
        CreditReservation settled = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, 20L,
                ReservationStatus.SETTLED, NOW, NOW);
        CreditReservation released = new CreditReservation(
                reservationId, userId, "teammate_turn", sourceId, scopeId, 50, null,
                ReservationStatus.RELEASED, NOW, NOW);

        when(repository.findByIdForUpdate(reservationId)).thenReturn(Optional.of(reserved));
        when(repository.settleLocked(eq(reserved), eq(20L), any(), eq(NOW))).thenReturn(settled);
        when(repository.releaseLocked(reserved, NOW)).thenReturn(released);

        assertThat(service(true).settle(reservationId, 20)).isEqualTo(settled);
        assertThat(service(true).release(reservationId)).isEqualTo(released);

        when(repository.findById(reservationId)).thenReturn(Optional.of(settled));
        assertThat(service(false).settle(reservationId, 10)).isEqualTo(settled);
        assertThat(service(false).release(reservationId)).isEqualTo(settled);
    }
}

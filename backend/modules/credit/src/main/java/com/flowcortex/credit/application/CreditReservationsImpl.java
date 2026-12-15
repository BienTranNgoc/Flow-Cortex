package com.flowcortex.credit.application;

import com.flowcortex.credit.api.CreditReservation;
import com.flowcortex.credit.api.CreditReservations;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.credit.api.ReservationStatus;
import com.flowcortex.credit.infrastructure.CreditReservationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CreditReservationsImpl implements CreditReservations {

    private final boolean enabled;
    private final CreditReservationRepository repository;
    private final Clock clock;

    CreditReservationsImpl(CreditProperties properties, CreditReservationRepository repository, Clock clock) {
        this.enabled = properties.enabled();
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public CreditReservation reserve(UUID userId, String sourceKind, UUID sourceId, UUID scopeId, long maxCredits) {
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
        if (sourceKind == null || sourceKind.isBlank()) {
            throw new IllegalArgumentException("sourceKind must not be blank");
        }
        if (sourceId == null) {
            throw new IllegalArgumentException("sourceId must not be null");
        }
        if (maxCredits <= 0) {
            throw new IllegalArgumentException("maxCredits must be positive");
        }
        Instant now = clock.instant();
        if (!enabled) {
            return new CreditReservation(UUID.randomUUID(), userId, sourceKind, sourceId, scopeId,
                    0L, 0L, ReservationStatus.RELEASED, now, now);
        }
        Optional<CreditReservation> created = repository.reserveAtomic(
                UUID.randomUUID(), userId, sourceKind, sourceId, scopeId, maxCredits, now);
        if (created.isPresent()) {
            return created.get();
        }
        long balance = repository.walletBalance(userId);
        throw new InsufficientCreditsException(balance, maxCredits);
    }

    @Override
    @Transactional
    public CreditReservation settle(UUID reservationId, long actualCredits) {
        if (reservationId == null) {
            throw new IllegalArgumentException("reservationId must not be null");
        }
        if (actualCredits < 0) {
            throw new IllegalArgumentException("actualCredits must be >= 0");
        }
        if (!enabled) {
            return repository.findById(reservationId).orElseGet(() -> noOpReleased(reservationId));
        }
        CreditReservation existing = repository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown reservation: " + reservationId));
        if (existing.status() != ReservationStatus.RESERVED) {
            return existing;
        }
        if (actualCredits > existing.reservedAmount()) {
            throw new IllegalArgumentException("actualCredits exceeds reservedAmount");
        }
        return repository.settleLocked(existing, actualCredits, UUID.randomUUID(), clock.instant());
    }

    @Override
    @Transactional
    public CreditReservation release(UUID reservationId) {
        if (reservationId == null) {
            throw new IllegalArgumentException("reservationId must not be null");
        }
        if (!enabled) {
            return repository.findById(reservationId).orElseGet(() -> noOpReleased(reservationId));
        }
        CreditReservation existing = repository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown reservation: " + reservationId));
        if (existing.status() != ReservationStatus.RESERVED) {
            return existing;
        }
        return repository.releaseLocked(existing, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public long spentSince(UUID userId, String sourceKind, UUID scopeId, Instant since) {
        if (sourceKind == null || sourceKind.isBlank()) {
            throw new IllegalArgumentException("sourceKind must not be blank");
        }
        if (since == null) {
            throw new IllegalArgumentException("since must not be null");
        }
        return repository.spentSince(userId, sourceKind, scopeId, since);
    }

    private CreditReservation noOpReleased(UUID reservationId) {
        Instant now = clock.instant();
        return new CreditReservation(reservationId, null, "", null, null,
                0L, 0L, ReservationStatus.RELEASED, now, now);
    }
}

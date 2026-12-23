package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.domain.CreditAdjustment;
import com.flowcortex.credit.infrastructure.CreditAdjustmentRepository;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.StepUpProofs;
import com.flowcortex.user.api.StepUpPurpose;
import com.flowcortex.user.api.StepUpRequiredException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CreditAdjustmentsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final CreditAdjustmentRepository repository = mock(CreditAdjustmentRepository.class);
    private final CreditAccounts accounts = mock(CreditAccounts.class);
    private final StepUpProofs proofs = mock(StepUpProofs.class);
    private final CreditAdjustments adjustments = new CreditAdjustments(repository, accounts, proofs,
            new CreditProperties(true, 500), Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID actor = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();

    private CreditAdjustment earlier(long amount) {
        return new CreditAdjustment(UUID.randomUUID(), member, actor, amount, "goodwill", key, NOW);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 501, -501, Long.MIN_VALUE, Long.MAX_VALUE})
    void anAmountOutsideTheLimitIsRefusedBeforeTheProofIsSpent(long amount) {
        assertThatThrownBy(() -> adjustments.adjust(actor, member, amount, "goodwill", key, "proof"))
                .isInstanceOf(UnprocessableEntityException.class)
                .extracting(e -> ((UnprocessableEntityException) e).getCode())
                .isEqualTo(CreditAdjustments.BAD_AMOUNT);
        verifyNoInteractions(proofs, repository);
    }

    @ParameterizedTest
    @ValueSource(longs = {500, -500})
    void anAmountAtTheLimitIsRecordedAndApplied(long amount) {
        when(repository.find(actor, key)).thenReturn(Optional.empty());
        when(repository.record(any())).thenReturn(true);
        when(repository.apply(any())).thenReturn(true);

        CreditAdjustment done = adjustments.adjust(actor, member, amount, "  goodwill ", key, "proof");

        assertThat(done).isEqualTo(new CreditAdjustment(done.id(), member, actor, amount, "goodwill", key, NOW));
        verify(proofs).consume(actor, StepUpPurpose.CREDIT_ADJUSTMENT, "proof");
        verify(repository).apply(done);
    }

    @Test
    void withoutAProofNothingIsWritten() {
        when(repository.find(actor, key)).thenReturn(Optional.empty());
        doThrow(new StepUpRequiredException()).when(proofs).consume(actor, StepUpPurpose.CREDIT_ADJUSTMENT, null);

        assertThatThrownBy(() -> adjustments.adjust(actor, member, 10, "goodwill", key, null))
                .isInstanceOf(StepUpRequiredException.class);
        verify(repository, never()).record(any());
        verify(repository, never()).apply(any());
    }

    @Test
    void aRepeatedKeyAnswersTheFirstAdjustmentWithoutAProofOrASecondMovement() {
        CreditAdjustment first = earlier(10);
        when(repository.find(actor, key)).thenReturn(Optional.of(first));

        assertThat(adjustments.adjust(actor, member, 10, "goodwill", key, null)).isEqualTo(first);
        verifyNoInteractions(proofs);
        verify(repository, never()).apply(any());
    }

    @Test
    void aConcurrentUseOfTheKeyThatWonIsAnsweredAsARepeat() {
        CreditAdjustment first = earlier(10);
        when(repository.find(actor, key)).thenReturn(Optional.empty()).thenReturn(Optional.of(first));
        when(repository.record(any())).thenReturn(false);

        assertThat(adjustments.adjust(actor, member, 10, "goodwill", key, "proof")).isEqualTo(first);
        verify(repository, never()).apply(any());
    }

    @Test
    void aKeyUsedForAnotherAdjustmentIsAConflict() {
        CreditAdjustment first = earlier(10);
        when(repository.find(actor, key)).thenReturn(Optional.of(first));

        assertThatThrownBy(() -> adjustments.adjust(actor, member, -10, "goodwill", key, "proof"))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getCode()).isEqualTo(CreditAdjustments.KEY_REUSED);
    }

    @Test
    void aRemovalTheBalanceDoesNotHoldIsRefused() {
        when(repository.find(actor, key)).thenReturn(Optional.empty());
        when(repository.record(any())).thenReturn(true);
        when(repository.apply(any())).thenReturn(false);

        assertThatThrownBy(() -> adjustments.adjust(actor, member, -10, "goodwill", key, "proof"))
                .isInstanceOf(UnprocessableEntityException.class)
                .extracting(e -> ((UnprocessableEntityException) e).getCode())
                .isEqualTo(CreditAdjustments.BELOW_ZERO);
    }

    @Test
    void theLimitMustBePositive() {
        assertThatThrownBy(() -> new CreditProperties(true, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(adjustments.limit()).isEqualTo(500);
    }
}

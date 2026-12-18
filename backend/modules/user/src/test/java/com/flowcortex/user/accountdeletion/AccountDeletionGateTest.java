package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.user.accountdeletion.AccountDeletionRequestRepository.Projection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountDeletionGateTest {

    private final AccountDeletionRequestRepository requests = mock(AccountDeletionRequestRepository.class);
    private final Instant now = Instant.parse("2026-02-01T12:00:00Z");
    private final AccountDeletionGate gate = new AccountDeletionGate(requests, Clock.fixed(now, ZoneOffset.UTC));
    private final UUID userId = UUID.randomUUID();

    @Test
    void returnsEmptyWhenUserNotFoundOrProjectionNull() {
        when(requests.projection(userId)).thenReturn(Optional.empty());
        assertThat(gate.holds(userId)).isFalse();
        assertThat(gate.view(userId)).isEmpty();

        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(null, null)));
        assertThat(gate.holds(userId)).isFalse();
        assertThat(gate.view(userId)).isEmpty();
    }

    @Test
    void returnsViewWhenPendingOrExpired() {
        Instant req = now.minusSeconds(60);
        Instant sched = now.plusSeconds(3600);
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(req, sched)));

        assertThat(gate.holds(userId)).isTrue();
        assertThat(gate.view(userId)).contains(new AccountDeletionView(AccountDeletionState.PENDING, req, sched));

        Instant past = now.minusSeconds(10);
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(req, past)));
        assertThat(gate.view(userId)).contains(new AccountDeletionView(AccountDeletionState.EXPIRED, req, past));
    }
}

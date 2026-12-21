package com.flowcortex.onboarding.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.domain.FirstResultState;
import com.flowcortex.onboarding.infrastructure.FirstResultRepository;
import com.flowcortex.onboarding.infrastructure.FirstResultRepository.Reported;
import com.flowcortex.workflow.api.CompletedRuns;
import com.flowcortex.workflow.api.CompletedRuns.CompletedRunRef;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FirstResultServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private final UUID userId = UUID.randomUUID();
    private FirstResultRepository reports;
    private CompletedRuns runHistory;
    private FirstResultService service;

    @BeforeEach
    void setUp() {
        reports = mock(FirstResultRepository.class);
        runHistory = mock(CompletedRuns.class);
        service = new FirstResultService(reports, runHistory, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void claimReturnsEmptyWhenMemberHasNoCompletedRun() {
        when(runHistory.earliestCompletedRun(userId)).thenReturn(Optional.empty());

        assertThat(service.claim(userId)).isEmpty();
        verifyNoInteractions(reports);
    }

    @Test
    void claimInsertsAndReturnsEarliestRunWithItsFinishedTimestamp() {
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        Instant finishedAt = Instant.parse("2026-11-10T08:00:00Z");
        Reported reported = new Reported(runId, workflowId);
        when(runHistory.earliestCompletedRun(userId))
                .thenReturn(Optional.of(new CompletedRunRef(runId, workflowId, finishedAt)));
        when(reports.insertClaim(userId, runId, workflowId, finishedAt, NOW)).thenReturn(Optional.of(reported));

        assertThat(service.claim(userId)).contains(reported);
    }

    @Test
    void claimFallsBackToClockWhenFinishedAtIsNullAndReturnsEmptyIfAlreadyClaimed() {
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        when(runHistory.earliestCompletedRun(userId))
                .thenReturn(Optional.of(new CompletedRunRef(runId, workflowId, null)));
        when(reports.insertClaim(userId, runId, workflowId, NOW, NOW)).thenReturn(Optional.empty());

        assertThat(service.claim(userId)).isEmpty();
        verify(reports).insertClaim(userId, runId, workflowId, NOW, NOW);
    }

    @Test
    void stateDelegatesToReportExistenceAndFirstRunFlag() {
        when(reports.exists(userId)).thenReturn(true, false, false);

        assertThat(service.state(userId, true)).isEqualTo(FirstResultState.REPORTED);
        assertThat(service.state(userId, true)).isEqualTo(FirstResultState.PENDING);
        assertThat(service.state(userId, false)).isEqualTo(FirstResultState.NONE);
    }
}

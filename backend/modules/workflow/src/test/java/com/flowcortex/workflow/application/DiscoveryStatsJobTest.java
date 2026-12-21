package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.infrastructure.WorkflowDiscoveryStats;
import com.flowcortex.workflow.infrastructure.WorkflowDiscoveryStats.Counts;
import com.flowcortex.workflow.infrastructure.WorkflowDiscoveryStats.Row;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DiscoveryStatsJobTest {

    @Test
    void computesUpsertsAndPrunesDiscoveryStats() {
        WorkflowDiscoveryStats stats = mock(WorkflowDiscoveryStats.class);
        Instant now = Instant.parse("2026-12-20T10:00:00Z");
        DiscoveryStatsJob job = new DiscoveryStatsJob(stats, Clock.fixed(now, ZoneOffset.UTC), 600_000L);

        assertThat(job.name()).isEqualTo("workflow.discovery-stats");
        assertThat(job.interval()).isEqualTo(Duration.ofMillis(600_000L));

        UUID wfId = UUID.randomUUID();
        when(stats.compute(now)).thenReturn(List.of(new Counts(wfId, 5, 2, 10)));
        when(stats.removeOutsideCatalogue()).thenReturn(3);

        job.run();

        List<Row> expected = List.of(new Row(wfId, 5, 2, 10, DiscoveryScores.trending(5, 2)));
        verify(stats).upsert(eq(expected), eq(now));
        verify(stats).removeOutsideCatalogue();
    }
}

package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.AdminWorkflowFilter;
import com.flowcortex.workflow.api.AdminWorkflowRow;
import com.flowcortex.workflow.api.BuilderSummaryView;
import com.flowcortex.workflow.api.DayCount;
import com.flowcortex.workflow.api.WorkflowReportView;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.infrastructure.WorkflowUsageQueries;
import com.flowcortex.workflow.infrastructure.WorkflowUsageQueries.BuilderTotals;
import com.flowcortex.workflow.infrastructure.WorkflowUsageQueries.RunAggregate;
import com.flowcortex.workflow.infrastructure.WorkflowUsageQueries.WorkflowRow;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowUsageImplTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowUsageQueries queries;
    private UserDirectory userDirectory;
    private WorkflowUsageImpl service;

    @BeforeEach
    void setUp() {
        queries = mock(WorkflowUsageQueries.class);
        userDirectory = mock(UserDirectory.class);
        service = new WorkflowUsageImpl(queries, userDirectory, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void listAndExportHandleEmptyAndHydratedWorkflowRows() {
        AdminWorkflowFilter filter = mock(AdminWorkflowFilter.class);
        when(queries.pageWorkflows(eq(filter), eq(0), eq(10), any(Instant.class))).thenReturn(List.of());
        when(queries.countWorkflows(filter)).thenReturn(0L);
        assertThat(service.listWorkflows(filter, 0, 10).items()).isEmpty();

        UUID wf1 = UUID.randomUUID();
        UUID wf2 = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        WorkflowRow r1 = new WorkflowRow(wf1, "WF1", owner, "published", true, 3, NOW, NOW);
        WorkflowRow r2 = new WorkflowRow(wf2, "WF2", owner, "draft", false, 1, NOW, NOW);

        when(queries.pageWorkflows(eq(filter), eq(0), eq(WorkflowUsage.EXPORT_LIMIT), any(Instant.class))).thenReturn(List.of(r1, r2));
        when(queries.countWorkflows(filter)).thenReturn(2L);
        when(queries.runAggregates(eq(List.of(wf1, wf2)), any(Instant.class)))
                .thenReturn(Map.of(wf1, new RunAggregate(10L, 4L, NOW)));
        when(userDirectory.findEmailsByIds(List.of(owner))).thenReturn(Map.of(owner, "owner@test"));

        PageView<AdminWorkflowRow> exported = service.exportWorkflows(filter);
        assertThat(exported.total()).isEqualTo(2L);
        assertThat(exported.items().get(0).ownerEmail()).isEqualTo("owner@test");
        assertThat(exported.items().get(0).runs()).isEqualTo(10L);
        assertThat(exported.items().get(1).runs()).isZero();
    }

    @Test
    void reportBuilderSummaryAndBuilderChartReturnExpectedViews() {
        UUID wfId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        when(queries.findWorkflow(wfId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.report(wfId)).isInstanceOf(NotFoundException.class);

        WorkflowRow row = new WorkflowRow(wfId, "WF", owner, "published", false, 2, NOW, NOW);
        when(queries.findWorkflow(wfId)).thenReturn(Optional.of(row));
        when(queries.runAggregates(eq(List.of(wfId)), any(Instant.class)))
                .thenReturn(Map.of(wfId, new RunAggregate(5L, 2L, NOW)));
        when(userDirectory.findEmailsByIds(List.of(owner))).thenReturn(Map.of(owner, "o@t"));
        when(queries.statusCounts(wfId)).thenReturn(Map.of("completed", 3L));
        when(queries.dailyCounts(eq(wfId), any(Instant.class), eq(DailySeries.ZONE)))
                .thenReturn(List.of(new DayCount(LocalDate.of(2026, 12, 20), 2L, 0L)));

        WorkflowReportView report = service.report(wfId);
        assertThat(report.countsByStatus()).hasSize(RunStatus.values().length);
        assertThat(report.countsByStatus().get("completed")).isEqualTo(3L);
        assertThat(report.countsByStatus().get("error")).isZero();
        assertThat(report.series()).hasSize(30);

        when(queries.builderTotals(owner)).thenReturn(new BuilderTotals(4L, 2L, 11L));
        BuilderSummaryView summary = service.builderSummary(owner);
        assertThat(summary).isEqualTo(new BuilderSummaryView(4L, 2L, 11L));

        when(queries.dailyCountsForOwner(eq(owner), any(Instant.class), eq(DailySeries.ZONE)))
                .thenReturn(List.of());
        List<DayCount> chart = service.builderChart(owner, 7);
        assertThat(chart).hasSize(7);
    }
}

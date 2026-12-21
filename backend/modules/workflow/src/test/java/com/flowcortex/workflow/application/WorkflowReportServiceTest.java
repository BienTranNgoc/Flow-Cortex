package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.WorkflowReportRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

class WorkflowReportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowRepository workflows;
    private WorkflowReportRepository reports;
    private JdbcTemplate jdbc;
    private WorkflowReportService service;

    private final UUID callerId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        workflows = mock(WorkflowRepository.class);
        reports = mock(WorkflowReportRepository.class);
        jdbc = mock(JdbcTemplate.class);
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            handler.processRow(mock(ResultSet.class));
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any());

        service = new WorkflowReportService(workflows, reports, jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void reportRefusesInvisibleOwnAndRateLimitedWorkflows() {
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.report(callerId, workflowId, "spam", "details"))
                .isInstanceOf(NotFoundException.class);

        Workflow own = mock(Workflow.class);
        when(own.getOwnerId()).thenReturn(callerId);
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(own));
        assertThatThrownBy(() -> service.report(callerId, workflowId, "spam", "details"))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        Workflow other = mock(Workflow.class);
        when(other.getOwnerId()).thenReturn(ownerId);
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(other));
        when(reports.existsByWorkflowIdAndReporterId(workflowId, callerId)).thenReturn(false);
        when(reports.countByReporterIdAndCreatedAtAfter(callerId, NOW.minus(WorkflowReportService.BOUND_WINDOW)))
                .thenReturn((long) ModerationRules.REPORTS_PER_HOUR);
        assertThatThrownBy(() -> service.report(callerId, workflowId, "spam", "details"))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    @Test
    void reportIsIdempotentAndInsertsWhenAllowed() {
        Workflow other = mock(Workflow.class);
        when(other.getOwnerId()).thenReturn(ownerId);
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(other));

        when(reports.existsByWorkflowIdAndReporterId(workflowId, callerId)).thenReturn(true);
        service.report(callerId, workflowId, "spam", "details");
        verify(reports, never()).insertIfAbsent(any(), any(), any(), any(), any(), any());

        when(reports.existsByWorkflowIdAndReporterId(workflowId, callerId)).thenReturn(false);
        when(reports.countByReporterIdAndCreatedAtAfter(callerId, NOW.minus(WorkflowReportService.BOUND_WINDOW)))
                .thenReturn(0L);
        service.report(callerId, workflowId, "spam", "  bad workflow  ");
        verify(reports).insertIfAbsent(any(UUID.class), eq(workflowId), eq(callerId), eq("spam"),
                eq("bad workflow"), eq(NOW));
    }
}

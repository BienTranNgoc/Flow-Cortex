package com.flowcortex.workflow.api.runhistory;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunHistoryApiTypesTest {

    @Test
    void runHistoryPatchIsEmptyChecksBothFields() {
        assertThat(new RunHistoryPatch(false, null, null).isEmpty()).isTrue();
        assertThat(new RunHistoryPatch(true, null, null).isEmpty()).isFalse();
        assertThat(new RunHistoryPatch(true, "Title", null).isEmpty()).isFalse();
        assertThat(new RunHistoryPatch(false, null, Boolean.TRUE).isEmpty()).isFalse();
        assertThat(new RunHistoryPatch(true, "Title", Boolean.FALSE).isEmpty()).isFalse();
    }

    @Test
    void runHistoryFilterNoneHasAllDefaults() {
        RunHistoryFilter filter = RunHistoryFilter.none();
        assertThat(filter.status()).isNull();
        assertThat(filter.workflowId()).isNull();
        assertThat(filter.from()).isNull();
        assertThat(filter.to()).isNull();
        assertThat(filter.favoriteOnly()).isFalse();
    }

    @Test
    void runHistoryRequestExceptionCarriesFieldAndDetail() {
        LocalizedMessage detail = new LocalizedMessage("runhistory.invalid");
        RunHistoryRequestException ex = new RunHistoryRequestException("status", detail);
        assertThat(ex.field()).isEqualTo("status");
        assertThat(ex.detail()).isEqualTo(detail);
        assertThat(ex.getMessage()).contains("status");
    }

    @Test
    void runHistoryRecordsRetainAllComponents() {
        UUID runId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        Instant started = Instant.parse("2026-12-01T10:00:00Z");
        Instant finished = Instant.parse("2026-12-01T10:01:00Z");
        LocalDate day = LocalDate.of(2026, 12, 1);

        RunHistoryItem item = new RunHistoryItem(runId, wfId, "WF", "My run", "completed", true,
                started, finished, 60L, 12L, null);
        assertThat(item.id()).isEqualTo(runId);
        assertThat(item.favorite()).isTrue();

        RunTrayView tray = new RunTrayView(List.of(item), List.of(item));
        assertThat(tray.active()).containsExactly(item);
        assertThat(tray.recent()).containsExactly(item);

        RunExport export = new RunExport(List.of(item), 1L);
        assertThat(export.items()).containsExactly(item);
        assertThat(export.total()).isEqualTo(1L);

        WorkflowOption option = new WorkflowOption(wfId, "WF");
        assertThat(option.id()).isEqualTo(wfId);
        assertThat(option.name()).isEqualTo("WF");

        UsageDay usageDay = new UsageDay(day, 5, 1, 20L);
        TopWorkflowView top = new TopWorkflowView(wfId, "WF", 5, 20L, 4.0);
        UsageSummaryView summary = new UsageSummaryView(7, day, day, 5, 4, 1, 20.0, 20L, 100L,
                List.of(usageDay), List.of(top));
        assertThat(summary.days()).isEqualTo(7);
        assertThat(summary.series()).containsExactly(usageDay);
        assertThat(summary.topWorkflows()).containsExactly(top);
    }
}

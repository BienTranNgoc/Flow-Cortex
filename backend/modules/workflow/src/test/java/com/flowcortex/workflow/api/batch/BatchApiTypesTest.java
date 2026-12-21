package com.flowcortex.workflow.api.batch;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BatchApiTypesTest {

    @Test
    void batchFormatExposesWireValues() {
        assertThat(BatchFormat.CSV.wire()).isEqualTo("csv");
        assertThat(BatchFormat.JSON.wire()).isEqualTo("json");
        assertThat(BatchFormat.JSONL.wire()).isEqualTo("jsonl");
        assertThat(BatchFormat.values()).hasSize(3);
        assertThat(BatchFormat.valueOf("CSV")).isEqualTo(BatchFormat.CSV);
    }

    @Test
    void batchRequestExceptionCarriesFieldAndDetail() {
        LocalizedMessage detail = new LocalizedMessage("batch.invalid");
        BatchRequestException ex = new BatchRequestException("rows", detail);
        assertThat(ex.field()).isEqualTo("rows");
        assertThat(ex.detail()).isEqualTo(detail);
        assertThat(ex.getMessage()).contains("rows");
    }

    @Test
    void batchRecordsRetainAllComponents() {
        UUID id = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID parentId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-01T10:00:00Z");

        BatchView view = new BatchView(id, wfId, "WF", "Batch 1", "running", 2, 10, 3, 2, 4, 1, 0,
                null, null, parentId, now, now);
        assertThat(view.id()).isEqualTo(id);
        assertThat(view.workflowId()).isEqualTo(wfId);
        assertThat(view.totalRows()).isEqualTo(10);
        assertThat(view.parentBatchId()).isEqualTo(parentId);

        BatchRowView row = new BatchRowView(0, 1, "input", "completed", runId, null, null, now, now);
        assertThat(row.rowIndex()).isZero();
        assertThat(row.sourceRowIndex()).isEqualTo(1);
        assertThat(row.runId()).isEqualTo(runId);

        CreateBatch create = new CreateBatch(List.of("a", "b"), null, BatchFormat.CSV, true, "My batch", 2, true);
        assertThat(create.rows()).containsExactly("a", "b");
        assertThat(create.format()).isEqualTo(BatchFormat.CSV);
        assertThat(create.skipFirstLine()).isTrue();
        assertThat(create.acknowledgeCost()).isTrue();
    }
}

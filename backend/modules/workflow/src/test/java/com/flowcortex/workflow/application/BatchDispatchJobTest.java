package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.infrastructure.BatchRunRepository;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class BatchDispatchJobTest {

    @Test
    void reportsMetadataAndDispatchesOpenBatchesWhenEnabled() {
        BatchRunRepository batches = mock(BatchRunRepository.class);
        BatchDispatcher dispatcher = mock(BatchDispatcher.class);
        Duration interval = Duration.ofSeconds(5);
        BatchDispatchJob job = new BatchDispatchJob(batches, dispatcher, true, interval);

        assertThat(job.name()).isEqualTo("workflow.batch-dispatch");
        assertThat(job.interval()).isEqualTo(interval);

        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        when(batches.findOpenForDispatch(PageRequest.of(0, BatchDispatchJob.CANDIDATES)))
                .thenReturn(List.of(id1, id2));

        job.run();

        verify(dispatcher).request(id1);
        verify(dispatcher).request(id2);
    }

    @Test
    void doesNothingWhenDisabled() {
        BatchRunRepository batches = mock(BatchRunRepository.class);
        BatchDispatcher dispatcher = mock(BatchDispatcher.class);
        BatchDispatchJob job = new BatchDispatchJob(batches, dispatcher, false, Duration.ofSeconds(5));

        job.run();

        verifyNoInteractions(batches, dispatcher);
    }
}

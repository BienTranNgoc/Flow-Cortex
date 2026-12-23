package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.WorkflowDataEntry;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a step gets for {@code {data:KEY}} through {@link InputResolver}. */
class DataStoreReadsTest {

    private final WorkflowDataEntryRepository entries = mock(WorkflowDataEntryRepository.class);
    private final InputResolver resolver = new InputResolver(new DataStoreReads(entries));
    private final WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in",
            Instant.EPOCH);

    private void stored(String key, String json) {
        when(entries.findReadableByRun(run.getId(), key)).thenReturn(Optional.of(new WorkflowDataEntry(
                UUID.randomUUID(), run.getWorkflowId(), key, "json", json, json.length(), Instant.EPOCH)));
    }

    @Test
    void aTextValueArrivesAsTextAndAnyOtherAsCompactJsonWithItsDigits() {
        stored("tone", "\"Thân thiện\\nngắn\"");
        stored("prices", "{\"a\": 1.00, \"b\": [3.141592653589793238462643]}");

        assertThat(resolver.resolveFor(run, 2, "{data:tone}", Map.of(1, "x"))).isEqualTo("Thân thiện\nngắn");
        assertThat(resolver.resolveFor(run, 2, "{data:prices}", Map.of(1, "x")))
                .isEqualTo("{\"a\":1.00,\"b\":[3.141592653589793238462643]}");
    }

    @Test
    void theFirstStepMayReadAnEntryInPlaceOfTheRunInput() {
        stored("tone", "\"calm\"");

        assertThat(resolver.resolveFor(run, 1, "{data:tone}", Map.of())).isEqualTo("calm");
        assertThat(resolver.resolveFor(run, 1, null, Map.of())).isEqualTo("in");
    }

    @Test
    void aReferenceInsideAnAnswerAnEntryOrAnOutputIsTextAndIsNeverReadInTurn() {
        stored("tone", "\"{input:topic}\"");
        run.withInputValues("{\"topic\":\"{data:tone}\"}");
        Map<Integer, String> outputs = Map.of(1, "{data:tone}");

        assertThat(resolver.resolveFor(run, 1, "{input:topic}", Map.of())).isEqualTo("{data:tone}");
        assertThat(resolver.resolveFor(run, 2, "{input:topic}", outputs)).isEqualTo("{data:tone}");
        assertThat(resolver.resolveFor(run, 2, "{data:tone}", outputs)).isEqualTo("{input:topic}");
        assertThat(resolver.resolveFor(run, 2, "{step:1}", outputs)).isEqualTo("{data:tone}");
        assertThat(resolver.resolveFor(run, 2, null, outputs)).isEqualTo("{data:tone}");
    }

    @Test
    void anUnknownKeyFailsWithItsNameAndItsOwnCode() {
        when(entries.findReadableByRun(run.getId(), "gone")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolveFor(run, 2, "{data:gone}", Map.of(1, "x")))
                .isInstanceOfSatisfying(StepFailedException.class, e -> {
                    assertThat(e.code()).isEqualTo("data_store_key_not_found");
                    assertThat(e.getMessage()).contains("'gone'");
                });
    }
}

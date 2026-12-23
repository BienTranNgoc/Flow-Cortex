package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

/** The {@code data_store.set} step writes one entry as the run's owner and says what it wrote. */
class DataStoreSetStepExecutorTest {

    private static final UUID RUN = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final String CONFIG = "{\"key\":\"last\"}";

    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final WorkflowDataStore store = mock(WorkflowDataStore.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<WorkflowDataStore> provider = mock(ObjectProvider.class);
    private final DataStoreSetStepExecutor executor = new DataStoreSetStepExecutor(runs, provider);

    @BeforeEach
    void aRunOfTheOwner() {
        when(runs.findById(RUN)).thenReturn(Optional.of(new WorkflowRun(RUN, WORKFLOW, OWNER, "in", Instant.EPOCH)));
        when(provider.getObject()).thenReturn(store);
        when(store.put(any(), any(), any(), any(JsonNode.class), any())).thenAnswer(call -> new WorkflowDataStore.Entry(
                call.getArgument(2), call.getArgument(3), call.getArgument(4), 7, false, Instant.EPOCH,
                Instant.EPOCH));
    }

    private String execute(String input, String config) {
        return executor.execute(new StepContext(RUN, UUID.randomUUID(), 2, "data_store.set", (short) 1, input, config,
                null));
    }

    private JsonNode written(String type) {
        ArgumentCaptor<JsonNode> value = ArgumentCaptor.forClass(JsonNode.class);
        verify(store).put(eq(Caller.member(OWNER)), eq(WORKFLOW), eq("last"), value.capture(), eq(type));
        return value.getValue();
    }

    private void assertFails(String input, String config, String code) {
        assertThatThrownBy(() -> execute(input, config)).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void theInputIsWrittenAndTheOutputNamesKeyTypeAndSize() {
        assertThat(execute("Xin chào", CONFIG))
                .isEqualTo("{\"key\":\"last\",\"dataType\":\"text\",\"sizeBytes\":7}");

        assertThat(written("text").textValue()).isEqualTo("Xin chào");
    }

    @Test
    void theTextOfTheConfigWinsOverTheInput() {
        execute("ignored", "{\"key\":\"last\",\"text\":\"fixed\"}");

        assertThat(written("text").textValue()).isEqualTo("fixed");
    }

    @Test
    void anObjectIsWrittenAsJsonWithItsDigits() {
        execute("{\"price\":1.00}", CONFIG);

        assertThat(written("json").toString()).isEqualTo("{\"price\":1.00}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"007", "true", "{broken", "1e99999999999", "[1] and more"})
    void whatIsNoObjectOrListStaysTheTextItIs(String input) {
        execute(input, CONFIG);

        assertThat(written("text").textValue()).isEqualTo(input);
    }

    @Test
    void anotherMembersRunIsRefused() {
        when(store.put(any(), any(), any(), any(JsonNode.class), any())).thenThrow(new LocalizedStatusException(
                HttpStatus.FORBIDDEN, new LocalizedMessage("workflow.notOwner")));

        assertFails("x", CONFIG, "data_store_set_not_owner");
    }

    @Test
    void aFullStoreIsNamedInTheError() {
        when(store.put(any(), any(), any(), any(JsonNode.class), any())).thenThrow(new UnprocessableEntityException(
                new LocalizedMessage("workflow.dataStore.quotaExceeded", 100), "DATA_STORE_QUOTA_EXCEEDED"));

        assertThatThrownBy(() -> execute("x", CONFIG)).isInstanceOf(StepFailedException.class)
                .hasMessageContaining("'last'").hasMessageContaining("100 entries");
    }

    @Test
    void nothingToWriteAndABadConfigAreRefused() {
        assertFails(" ", CONFIG, "data_store_set_invalid");
        assertFails(null, CONFIG, "data_store_set_invalid");
        assertFails("x", "{\"key\":\"a b\"}", "step_config_invalid");
        assertFails("x", "{}", "step_config_invalid");
        assertFails("x", "{\"key\":\"last\",\"other\":1}", "step_config_invalid");
    }
}

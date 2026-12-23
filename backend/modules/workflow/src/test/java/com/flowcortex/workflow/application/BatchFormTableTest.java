package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.batch.BatchFormat;
import com.flowcortex.workflow.api.batch.BatchRequestException;
import com.flowcortex.workflow.api.batch.CreateBatch;
import com.flowcortex.workflow.domain.BatchRunRow;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.BatchRunRepository;
import com.flowcortex.workflow.infrastructure.BatchRunRowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** The table of a batch of a workflow with an input form, from the request to the stored answers of each row. */
class BatchFormTableTest {

    private static final List<InputField> FIELDS = List.of(text("tone", false), text("topic", true),
            text("extra", false));

    private final UUID caller = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();
    private final Workflow workflow = new Workflow(workflowId, caller, "Form", false);
    private final RunStartPreflight preflight = mock(RunStartPreflight.class);
    private final BatchRunRowRepository rows = mock(BatchRunRowRepository.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final BatchRunServiceImpl service = new BatchRunServiceImpl(mock(BatchRunRepository.class), rows,
            mock(WorkflowRepository.class), mock(WorkflowRunRepository.class), preflight,
            mock(StepExecutorRegistry.class), mock(DeliveryRepeats.class), transactions, mock(ApplicationEventPublisher.class),
            mock(JdbcTemplate.class), Clock.systemUTC());

    private static InputField text(String key, boolean required) {
        return new InputField(key, key, null, InputField.LONG_TEXT, required, null, null, null, null, null);
    }

    @BeforeEach
    void aWorkflowWithAForm() {
        doAnswer(call -> {
            Consumer<TransactionStatus> action = call.getArgument(0);
            action.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        when(preflight.resolve(caller, workflowId)).thenReturn(workflow);
        when(preflight.inputFields(caller, workflow)).thenReturn(FIELDS);
        when(preflight.checkStepsWithoutClaim(caller, workflow, false)).thenReturn(List.of());
    }

    private static CreateBatch pasted(String... lines) {
        return new CreateBatch(List.of(lines), null, null, false, null, 1, false);
    }

    private static CreateBatch file(String content) {
        return new CreateBatch(null, content, BatchFormat.CSV, true, null, 1, false);
    }

    @SuppressWarnings("unchecked")
    private List<String> stored(CreateBatch request) {
        service.create(caller, workflowId, request);
        ArgumentCaptor<List<BatchRunRow>> saved = ArgumentCaptor.forClass(List.class);
        verify(rows).saveAll(saved.capture());
        return saved.getValue().stream().map(BatchRunRow::getInput).toList();
    }

    @Test
    void anEmptyFirstOrLastCellOfAPastedRowKeepsItsColumn() {
        assertThat(stored(pasted("tone\ttopic\textra", "\tGreen tea\tx", "warm\tRice\t", "\tMilk\t")))
                .containsExactly("{\"topic\":\"Green tea\",\"extra\":\"x\"}",
                        "{\"tone\":\"warm\",\"topic\":\"Rice\"}", "{\"topic\":\"Milk\"}");
    }

    @Test
    void anEmptyFirstOrLastCellOfAFileKeepsItsColumn() {
        assertThat(stored(file("tone\ttopic\textra\r\n\tGreen tea\tx\r\n\r\n\tMilk\t\r\n")))
                .containsExactly("{\"topic\":\"Green tea\",\"extra\":\"x\"}", "{\"topic\":\"Milk\"}");
    }

    @Test
    void aFileMayStartWithAnUnnamedEmptyColumn() {
        assertThat(stored(file("\ttopic\n\tGreen tea"))).containsExactly("{\"topic\":\"Green tea\"}");
    }

    @Test
    void aRowWithMoreCellsThanTheHeaderIsRefusedWithTheLineItIsOn() {
        assertThatThrownBy(() -> service.create(caller, workflowId, file("tone,topic\nwarm,tea\n\nwarm,rice,\n")))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
                    assertThat(refused.getErrors()).containsOnlyKeys("rows[1]");
                    LocalizedMessage reason = refused.getErrors().get("rows[1]");
                    assertThat(reason.code()).isEqualTo("workflow.form.batch.tooManyCells");
                    assertThat(reason.args()).containsExactly(4);
                });
    }

    @Test
    void tooManyLinesWithTheHeaderCountedIsABadRequest() {
        String content = "topic\n" + String.join("\n", Collections.nCopies(BatchInput.MAX_ROWS, "tea"));

        assertThatThrownBy(() -> service.create(caller, workflowId, file(content)))
                .isInstanceOf(BatchRequestException.class);
    }
}

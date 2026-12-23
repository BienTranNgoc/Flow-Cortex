package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.schedule.ScheduleFrequency;
import com.flowcortex.workflow.api.schedule.SetSchedule;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository.ScheduleWithWorkflowName;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.util.ReflectionTestUtils;

/** What a schedule of a workflow with an input form stores, and what it shows when that cannot be read. */
class ScheduleFormAnswersTest {

    private final UUID caller = UUID.randomUUID();
    private final Workflow workflow = new Workflow(UUID.randomUUID(), caller, "Form", false);
    private final WorkflowScheduleRepository schedules = mock(WorkflowScheduleRepository.class);
    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final ServedDefinitions served = mock(ServedDefinitions.class);
    private final ScheduleServiceImpl service = new ScheduleServiceImpl(schedules, mock(ScheduleFireRepository.class),
            mock(ScheduleFires.class), workflows, served, mock(StepExecutorRegistry.class),
            mock(RunStartGuards.class), mock(MessageSource.class), mock(RequestLocale.class), Clock.systemUTC(), true);

    private WorkflowSchedule holding(String answers) {
        WorkflowSchedule row = ScheduleRows.daily(caller, Instant.now());
        ReflectionTestUtils.setField(row, "input", answers);
        ReflectionTestUtils.setField(row, "formInput", true);
        return row;
    }

    @Test
    void answersTooLongToBeReadBackAreRefusedBeforeAnythingIsStored() {
        List<InputField> fields = InputAnswersTest.longFields(11);
        when(workflows.findVisibleTo(workflow.getId(), caller)).thenReturn(Optional.of(workflow));
        when(served.inputFieldsFor(workflow, caller)).thenReturn(fields);
        Map<String, Object> answers = InputAnswersTest.longAnswers(fields);

        assertThatThrownBy(() -> service.set(caller, workflow.getId(), new SetSchedule(ScheduleFrequency.DAILY, null,
                null, LocalTime.of(8, 0), "UTC", false, null, false, answers)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getErrors()).hasSize(1));
        verifyNoInteractions(schedules);
    }

    @Test
    void oneScheduleWithUnreadableAnswersDoesNotHideTheOthers() {
        when(schedules.findPageVisible(eq(caller), any(), any())).thenReturn(new PageImpl<>(List.of(
                new ScheduleWithWorkflowName(holding("{broken"), "Broken"),
                new ScheduleWithWorkflowName(holding("{\"topic\":\"Tea\"}"), "Fine"))));

        var listed = service.list(caller, null, 0, 20).items();

        assertThat(listed).hasSize(2);
        assertThat(listed.get(0).schedule().values()).isNull();
        assertThat(listed.get(1).schedule().values()).containsEntry("topic", "Tea");
    }
}

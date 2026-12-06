package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.workflow.api.schedule.ScheduleRequestException;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository.ScheduleWithWorkflowName;
import org.springframework.test.util.ReflectionTestUtils;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import java.util.List;

/** The list's {@code status} filter: active, paused or absent pass; anything else is a 400 naming {@code status}. */
class ScheduleServiceImplListStatusTest {

    private final UUID caller = UUID.randomUUID();
    private final WorkflowScheduleRepository schedules = mock(WorkflowScheduleRepository.class);

    private ScheduleServiceImpl service(boolean enabled) {
        return new ScheduleServiceImpl(schedules, mock(ScheduleFireRepository.class), mock(ScheduleFires.class),
                mock(WorkflowRepository.class), mock(ServedDefinitions.class), mock(StepExecutorRegistry.class),
                mock(RunStartGuards.class), mock(MessageSource.class), mock(RequestLocale.class),
                Clock.fixed(Instant.parse("2026-11-24T00:00:00Z"), ZoneOffset.UTC), enabled);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"active", "paused"})
    void anAcceptedStatusReachesTheRepository(String status) {
        when(schedules.findPageVisible(eq(caller), status == null ? isNull() : eq(status), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        assertThat(service(true).list(caller, status, 0, 20).items()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"stopped", "ACTIVE", "", " active"})
    void anyOtherStatusIsRefusedNamingStatus(String status) {
        assertThatThrownBy(() -> service(true).list(caller, status, 0, 20))
                .isInstanceOfSatisfying(ScheduleRequestException.class,
                        e -> assertThat(e.field()).isEqualTo("status"));
        verify(schedules, never()).findPageVisible(any(), any(), any());
    }

    @Test
    void aBadStatusIsRefusedBeforeTheSwitchIsLookedAt() {
        assertThatThrownBy(() -> service(false).list(caller, "stopped", 0, 20))
                .isInstanceOf(ScheduleRequestException.class);
    }

    @Test
    void listItemsCarryThePauseReason() {
        WorkflowSchedule row = ScheduleRows.daily(caller, null);
        ReflectionTestUtils.setField(row, "status", WorkflowSchedule.PAUSED);
        ReflectionTestUtils.setField(row, "pauseReason", "textInputOnly");
        when(schedules.findPageVisible(eq(caller), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(new ScheduleWithWorkflowName(row, "Daily"))));

        assertThat(service(true).list(caller, null, 0, 20).items())
                .singleElement().satisfies(item -> assertThat(item.schedule().pauseReason()).isEqualTo("textInputOnly"));
    }
}

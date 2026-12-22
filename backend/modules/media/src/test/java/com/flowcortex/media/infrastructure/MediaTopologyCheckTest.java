package com.flowcortex.media.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ShutdownSignalException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;

class MediaTopologyCheckTest {

    private final RabbitAdmin admin = mock(RabbitAdmin.class);
    private final RabbitListenerEndpointRegistry listeners = mock(RabbitListenerEndpointRegistry.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final MediaTopologyCheck check = new MediaTopologyCheck(admin, listeners, events, scheduler);

    @Test
    void ignoresNonAcceptingTrafficEvent() {
        check.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.REFUSING_TRAFFIC));

        verify(admin, never()).initialize();
        verify(events, never()).publishEvent(any());
    }

    @Test
    void declaresTopologyAndStartsListenersOnFirstAcceptingTraffic() {
        MessageListenerContainer container = mock(MessageListenerContainer.class);
        when(listeners.getListenerContainers()).thenReturn(List.of(container));

        check.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.ACCEPTING_TRAFFIC));
        check.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.ACCEPTING_TRAFFIC));

        verify(admin, times(1)).initialize();
        verify(container).start();
        verify(events, never()).publishEvent(any());
        assertThat(MediaTopologyCheck.isDeclaring()).isFalse();
    }

    @Test
    void preconditionFailedStaysNotReadyAndDoesNotScheduleRetry() {
        AMQP.Channel.Close close = new AMQP.Channel.Close.Builder()
                .replyCode(AMQP.PRECONDITION_FAILED)
                .replyText("PRECONDITION_FAILED - inequivalent arg 'x-dead-letter-exchange'")
                .classId(50)
                .methodId(10)
                .build();
        ShutdownSignalException signal = new ShutdownSignalException(false, false, close, null);
        doThrow(new RuntimeException("declare failed", signal)).when(admin).initialize();

        check.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.ACCEPTING_TRAFFIC));

        assertThat(MediaTopologyCheck.isDeclaring()).isTrue();
        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        ArgumentCaptor<AvailabilityChangeEvent<?>> eventCaptor = ArgumentCaptor.forClass(AvailabilityChangeEvent.class);
        verify(events).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getState()).isEqualTo(ReadinessState.REFUSING_TRAFFIC);
    }

    @Test
    void transientFailureSchedulesRetryWithBackoffAndPublishesReadyOnRecovery() {
        ShutdownSignalException nonPrecondition = new ShutdownSignalException(
                false, false, new AMQP.Connection.Close.Builder().replyCode(500).replyText("err").build(), null);
        ShutdownSignalException otherChannelCode = new ShutdownSignalException(
                false, false,
                new AMQP.Channel.Close.Builder().replyCode(AMQP.NOT_FOUND).replyText("not found").build(), null);

        doThrow(new RuntimeException("broker down"))
                .doThrow(nonPrecondition)
                .doThrow(otherChannelCode)
                .doThrow(new RuntimeException("still down"))
                .doThrow(new RuntimeException("still down"))
                .doThrow(new RuntimeException("still down"))
                .doNothing()
                .when(admin).initialize();

        MessageListenerContainer container = mock(MessageListenerContainer.class);
        when(listeners.getListenerContainers()).thenReturn(List.of(container));

        check.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.ACCEPTING_TRAFFIC));
        assertThat(MediaTopologyCheck.isDeclaring()).isFalse();

        ArgumentCaptor<Runnable> runnableCaptor = ArgumentCaptor.forClass(Runnable.class);
        for (int i = 0; i < 6; i++) {
            verify(scheduler, times(i + 1)).schedule(runnableCaptor.capture(), any(Instant.class));
            runnableCaptor.getValue().run();
        }

        verify(container).start();
        ArgumentCaptor<AvailabilityChangeEvent<?>> eventCaptor = ArgumentCaptor.forClass(AvailabilityChangeEvent.class);
        verify(events, times(2)).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getAllValues().get(0).getState()).isEqualTo(ReadinessState.REFUSING_TRAFFIC);
        assertThat(eventCaptor.getAllValues().get(1).getState()).isEqualTo(ReadinessState.ACCEPTING_TRAFFIC);
    }
}

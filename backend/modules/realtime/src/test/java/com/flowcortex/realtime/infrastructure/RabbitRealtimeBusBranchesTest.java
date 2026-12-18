package com.flowcortex.realtime.infrastructure;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitOperations;

class RabbitRealtimeBusBranchesTest {

    @Test
    void dropsUnserializablePayloadAndHandlesBrokerFailureAndClosedExecutor() {
        RabbitOperations template = mock(RabbitOperations.class);
        doThrow(new RuntimeException("broker down")).when(template).send(anyString(), anyString(), any(Message.class));

        RabbitRealtimeBus bus = new RabbitRealtimeBus(template, 4);

        Object unserializable = new Object() {
            @SuppressWarnings("unused")
            public String getBroken() {
                throw new IllegalStateException("cannot serialize");
            }
        };
        assertThatCode(() -> bus.publish("doc:1", "evt", unserializable)).doesNotThrowAnyException();

        bus.publish("doc:1", "evt", Map.of("k", "v"));
        verify(template, timeout(1000)).send(anyString(), anyString(), any(Message.class));

        bus.close();
        assertThatCode(() -> bus.publish("doc:1", "evt", Map.of("k", "v"))).doesNotThrowAnyException();
    }
}

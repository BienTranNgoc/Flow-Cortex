package com.flowcortex.realtime.infrastructure;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.flowcortex.realtime.application.SseHub;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;

class RealtimeEventListenerTest {

    private SseHub hub;
    private RealtimeEventListener listener;

    @BeforeEach
    void setUp() {
        hub = mock(SseHub.class);
        listener = new RealtimeEventListener(hub);
    }

    @Test
    void forwardsValidJsonEventToHub() {
        Message msg = new Message("{\"topic\":\"doc:1\",\"type\":\"saved\",\"data\":{\"v\":2}}"
                .getBytes(StandardCharsets.UTF_8));

        listener.onMessage(msg);

        verify(hub).onEvent("doc:1", "saved", "{\"v\":2}");
    }

    @Test
    void dropsMalformedOrIncompleteMessages() {
        listener.onMessage(new Message("not-json".getBytes(StandardCharsets.UTF_8)));
        listener.onMessage(new Message("{\"topic\":123,\"type\":\"saved\",\"data\":{}}".getBytes(StandardCharsets.UTF_8)));
        listener.onMessage(new Message("{\"topic\":\"doc:1\",\"type\":null,\"data\":{}}".getBytes(StandardCharsets.UTF_8)));
        listener.onMessage(new Message("{\"topic\":\"doc:1\",\"type\":\"saved\"}".getBytes(StandardCharsets.UTF_8)));

        verify(hub, never()).onEvent(anyString(), anyString(), anyString());
    }
}

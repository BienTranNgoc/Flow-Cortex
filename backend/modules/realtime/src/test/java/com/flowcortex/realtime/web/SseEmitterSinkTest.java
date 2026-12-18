package com.flowcortex.realtime.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.flowcortex.realtime.application.SseFrame;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

class SseEmitterSinkTest {

    @Test
    @SuppressWarnings("unchecked")
    void sendCompleteAndOnCloseDelegateToEmitter() throws IOException {
        SseEmitter emitter = mock(SseEmitter.class);
        doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(emitter).onTimeout(any(Runnable.class));

        SseEmitterSink sink = new SseEmitterSink(emitter);
        verify(emitter).complete();

        sink.send(SseFrame.ping());
        sink.send(new SseFrame("1", "updated", "{\"ok\":true}", null));
        sink.send(new SseFrame(null, "ping", "{}", null));
        verify(emitter, times(3)).send(any(SseEventBuilder.class));

        sink.complete();
        verify(emitter, times(2)).complete();

        AtomicInteger closed = new AtomicInteger();
        doAnswer(inv -> {
            inv.getArgument(0, Consumer.class).accept(new IOException("broken pipe"));
            return null;
        }).when(emitter).onError(any(Consumer.class));

        sink.onClose(closed::incrementAndGet);
        verify(emitter).onCompletion(any(Runnable.class));
        org.assertj.core.api.Assertions.assertThat(closed.get()).isEqualTo(1);
    }
}

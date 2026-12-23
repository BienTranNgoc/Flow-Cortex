package com.flowcortex.chat.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTurn;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FallbackChatClientTest {

    private final LlmChatClient delegate = mock(LlmChatClient.class);

    private static LlmChatRequest request(String model) {
        return new LlmChatRequest(model, "sys", List.of(new LlmTurn.User("hi")), List.of(), 0.2, 1024, "en", 128);
    }

    private static LlmChatListener collecting(List<String> chunks, boolean cancelled) {
        return new LlmChatListener() {
            @Override
            public void onText(String chunk) {
                chunks.add(chunk);
            }

            @Override
            public void onToolCall(String name, String argsJson, String providerState) {
                chunks.add("tool:" + name);
            }

            @Override
            public boolean cancelled() {
                return cancelled;
            }
        };
    }

    @Test
    void fallsBackToNextModelWhenFirstFailsBeforeOutput() {
        List<String> chunks = new ArrayList<>();
        when(delegate.stream(any(), any())).thenAnswer(inv -> {
            LlmChatRequest req = inv.getArgument(0);
            LlmChatListener listener = inv.getArgument(1);
            if ("gemini-3.5-flash".equals(req.model())) {
                return new LlmChatOutcome.Failed(Kind.UPSTREAM);
            }
            listener.onText("Hello from fallback");
            return new LlmChatOutcome.Finished(req.model(), 4, 6, List.of());
        });

        FallbackChatClient client = new FallbackChatClient(delegate,
                List.of("gemini-3.5-flash", "gemini-3.5-flash-lite"));
        LlmChatOutcome outcome = client.stream(request("gemini-3.5-flash"), collecting(chunks, false));

        assertThat(outcome).isInstanceOf(LlmChatOutcome.Finished.class);
        assertThat(((LlmChatOutcome.Finished) outcome).model()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(chunks).containsExactly("Hello from fallback");
        ArgumentCaptor<LlmChatRequest> captor = ArgumentCaptor.forClass(LlmChatRequest.class);
        verify(delegate, times(2)).stream(captor.capture(), any());
        assertThat(captor.getAllValues()).extracting(LlmChatRequest::model)
                .containsExactly("gemini-3.5-flash", "gemini-3.5-flash-lite");
    }

    @Test
    void doesNotFallBackAfterPartialTextWasEmitted() {
        List<String> chunks = new ArrayList<>();
        when(delegate.stream(any(), any())).thenAnswer(inv -> {
            LlmChatListener listener = inv.getArgument(1);
            listener.onText("Partial ");
            return new LlmChatOutcome.Failed(Kind.UPSTREAM);
        });

        FallbackChatClient client = new FallbackChatClient(delegate,
                List.of("gemini-3.5-flash", "gemini-3.5-flash-lite"));
        LlmChatOutcome outcome = client.stream(request("gemini-3.5-flash"), collecting(chunks, false));

        assertThat(outcome).isEqualTo(new LlmChatOutcome.Failed(Kind.UPSTREAM));
        assertThat(chunks).containsExactly("Partial ");
        verify(delegate, times(1)).stream(any(), any());
    }

    @Test
    void prefersWinningModelOnSubsequentToolRounds() {
        List<String> seenModels = new ArrayList<>();
        when(delegate.stream(any(), any())).thenAnswer(inv -> {
            LlmChatRequest req = inv.getArgument(0);
            seenModels.add(req.model());
            if ("gemini-3.5-flash".equals(req.model())) {
                return new LlmChatOutcome.Failed(Kind.UPSTREAM);
            }
            return new LlmChatOutcome.Finished(req.model(), 2, 2, List.of());
        });

        FallbackChatClient client = new FallbackChatClient(delegate,
                List.of("gemini-3.5-flash", "gemini-3.5-flash-lite"));
        client.stream(request("gemini-3.5-flash"), collecting(new ArrayList<>(), false));
        client.stream(request("gemini-3.5-flash"), collecting(new ArrayList<>(), false));

        assertThat(seenModels).containsExactly("gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.5-flash-lite");
    }

    @Test
    void doesNotFallBackWhenBlockedOrCancelled() {
        when(delegate.stream(any(), any())).thenReturn(new LlmChatOutcome.Blocked("SAFETY"));

        FallbackChatClient client = new FallbackChatClient(delegate,
                List.of("gemini-3.5-flash", "gemini-3.5-flash-lite"));
        LlmChatOutcome outcome = client.stream(request("gemini-3.5-flash"), collecting(new ArrayList<>(), false));

        assertThat(outcome).isEqualTo(new LlmChatOutcome.Blocked("SAFETY"));
        verify(delegate, times(1)).stream(any(), any());
    }
}

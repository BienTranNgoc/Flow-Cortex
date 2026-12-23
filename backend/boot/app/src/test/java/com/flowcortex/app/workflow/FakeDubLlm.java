package com.flowcortex.app.workflow;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Stands in for the AI service in the dub ITs: records every request and answers with {@link #answer}. */
final class FakeDubLlm implements LlmSlots {

    final List<LlmSlotRequest> requests = new CopyOnWriteArrayList<>();
    volatile Function<LlmSlotRequest, LlmJsonResult> answer;

    FakeDubLlm() {
        reset();
    }

    void reset() {
        requests.clear();
        answer = request -> failed(LlmJsonResult.Kind.UPSTREAM);
    }

    static LlmJsonResult answered(String json) {
        return new LlmJsonResult.Answered(json, "stub", 1, 1);
    }

    static LlmJsonResult failed(LlmJsonResult.Kind kind) {
        return new LlmJsonResult.Failed(kind);
    }

    @Override
    public LlmJsonResult generateJson(LlmSlotRequest request) {
        requests.add(request);
        return answer.apply(request);
    }

    @Override
    public LlmSpeechResult speak(String slot, String text, String voice) {
        throw new UnsupportedOperationException("no dub IT voices text through this stub");
    }

    /** Short enough for the start-up checks of the other modules' slots. */
    @Override
    public Duration jsonWorstCase(String slot) {
        return Duration.ofSeconds(10);
    }

    @Override
    public Duration speechWorstCase(String slot) {
        return Duration.ofSeconds(10);
    }

    @Override
    public boolean canServe(String slot) {
        return true;
    }

    @Override
    public boolean canSpeak(String slot) {
        return true;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        FakeDubLlm fakeDubLlm() {
            return new FakeDubLlm();
        }
    }
}

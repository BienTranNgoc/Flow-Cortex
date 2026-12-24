package com.flowcortex.app.chat;

import com.flowcortex.chat.config.ChatLogProperties;
import com.flowcortex.chat.config.ChatLogSwitch;
import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.config.ChatProperties;
import com.flowcortex.chat.config.ChatSwitch;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A scriptable provider, a recording event seam that still forwards to the real realtime binding, and an
 * environment switch a test flips at runtime: every chat IT shares one application context, so none of them
 * may need a property of its own.
 */
@TestConfiguration(proxyBeanMethods = false)
class ChatTestConfig {

    @Bean
    @Primary
    StubChatClient stubChatClient() {
        return new StubChatClient();
    }

    @Bean
    @Primary
    RecordingEvents recordingEvents(@Qualifier("chatRealtimeEvents") ChatEvents realtime) {
        return new RecordingEvents(realtime);
    }

    @Bean
    @Primary
    SwitchableChatSwitch switchableChatSwitch(ChatProperties properties, JdbcTemplate jdbcTemplate) {
        return new SwitchableChatSwitch(properties, jdbcTemplate);
    }

    /** The environment half of the chat switch, on by default; the console half stays in the database. */
    static final class SwitchableChatSwitch extends ChatSwitch {

        private volatile boolean environmentEnabled = true;

        SwitchableChatSwitch(ChatProperties properties, JdbcTemplate jdbcTemplate) {
            super(properties, jdbcTemplate);
        }

        void environmentEnabled(boolean enabled) {
            environmentEnabled = enabled;
        }

        @Override
        public boolean envEnabled() {
            return environmentEnabled;
        }
    }

    @Bean
    @Primary
    SwitchableMemorySwitch switchableMemorySwitch(ChatMemoryProperties properties) {
        return new SwitchableMemorySwitch(properties);
    }

    /** Whether the chat remembers what members say: off by default, as in production. */
    static final class SwitchableMemorySwitch extends ChatMemorySwitch {

        private volatile boolean enabled;

        SwitchableMemorySwitch(ChatMemoryProperties properties) {
            super(properties);
        }

        void enabled(boolean on) {
            enabled = on;
        }

        @Override
        public boolean enabled() {
            return enabled;
        }
    }

    @Bean
    @Primary
    SwitchableLogSwitch switchableLogSwitch(ChatLogProperties properties) {
        return new SwitchableLogSwitch(properties);
    }

    /** Whether admins may read member conversations: as configured, so off, until a test turns it on. */
    static final class SwitchableLogSwitch extends ChatLogSwitch {

        private volatile boolean on;

        SwitchableLogSwitch(ChatLogProperties properties) {
            super(properties);
        }

        void on(boolean value) {
            on = value;
        }

        @Override
        public boolean enabled() {
            return on || super.enabled();
        }
    }

    @Bean
    @Primary
    ScriptedSlots scriptedSlots(@Qualifier("llmSlots") LlmSlots real) {
        return new ScriptedSlots(real);
    }

    /**
     * Answers the chat's slots ({@code chat-memory}, {@code chat-script}) from a script keyed by a marker the
     * request's text holds, and delegates every other slot and every other method to the real bean, so the tests
     * that share this context see the real slots.
     * A request no script matches fails {@code UPSTREAM}; a hold keeps the matching call in flight until released.
     */
    static final class ScriptedSlots implements LlmSlots {

        private static final Set<String> SCRIPTED = Set.of("chat-memory", "chat-script");

        private final LlmSlots real;
        private final Map<String, Queue<LlmJsonResult>> scripts = new ConcurrentHashMap<>();
        private final Map<String, Hold> holds = new ConcurrentHashMap<>();
        final List<LlmSlotRequest> requests = new CopyOnWriteArrayList<>();

        ScriptedSlots(LlmSlots real) {
            this.real = real;
        }

        /** A call in flight: {@code entered} opens when the call arrives, the call returns once released. */
        static final class Hold {

            final CountDownLatch entered = new CountDownLatch(1);
            private final CountDownLatch gate = new CountDownLatch(1);

            void release() {
                gate.countDown();
            }
        }

        void reset() {
            holds.values().forEach(Hold::release);
            holds.clear();
            scripts.clear();
            requests.clear();
        }

        /** The next calls whose text holds {@code marker} answer these results in order. */
        void script(String marker, LlmJsonResult... results) {
            scripts.computeIfAbsent(marker, key -> new ConcurrentLinkedQueue<>()).addAll(List.of(results));
        }

        /** Calls whose text holds {@code marker} block until the returned hold is released. */
        Hold hold(String marker) {
            Hold hold = new Hold();
            holds.put(marker, hold);
            return hold;
        }

        /** The learning requests whose text holds {@code marker}. */
        List<LlmSlotRequest> requestsFor(String marker) {
            return requests.stream().filter(request -> request.userText().contains(marker)).toList();
        }

        static LlmJsonResult answered(String json) {
            return new LlmJsonResult.Answered(json, "stub-model", 30, 10);
        }

        @Override
        public LlmJsonResult generateJson(LlmSlotRequest request) {
            if (!SCRIPTED.contains(request.slot())) {
                return real.generateJson(request);
            }
            requests.add(request);
            Hold hold = match(holds, request);
            if (hold != null) {
                hold.entered.countDown();
                try {
                    if (!hold.gate.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("hold was never released");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", e);
                }
            }
            Queue<LlmJsonResult> script = match(scripts, request);
            LlmJsonResult next = script == null ? null : script.poll();
            return next == null ? new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM) : next;
        }

        private static <T> T match(Map<String, T> byMarker, LlmSlotRequest request) {
            return byMarker.entrySet().stream().filter(entry -> request.userText().contains(entry.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
        }

        @Override
        public LlmSpeechResult speak(String slot, String text, String voice) {
            return real.speak(slot, text, voice);
        }

        @Override
        public Duration jsonWorstCase(String slot) {
            return real.jsonWorstCase(slot);
        }

        @Override
        public Duration speechWorstCase(String slot) {
            return real.speechWorstCase(slot);
        }

        @Override
        public boolean canServe(String slot) {
            return real.canServe(slot);
        }

        @Override
        public boolean canSpeak(String slot) {
            return real.canSpeak(slot);
        }
    }

    @Bean
    @Primary
    FailableOnboardingProfiles failableOnboardingProfiles(@Qualifier("onboardingProfilesImpl") OnboardingProfiles real) {
        return new FailableOnboardingProfiles(real);
    }

    /**
     * Reads through the real port, except for the members a test told it to fail for: the context is shared, so a
     * failure is keyed by member and never affects another test's member.
     */
    static final class FailableOnboardingProfiles implements OnboardingProfiles {

        private final OnboardingProfiles real;
        private final Set<UUID> failing = ConcurrentHashMap.newKeySet();

        FailableOnboardingProfiles(OnboardingProfiles real) {
            this.real = real;
        }

        void reset() {
            failing.clear();
        }

        /** Every read for {@code userId} throws until {@link #reset()}. */
        void failFor(UUID userId) {
            failing.add(userId);
        }

        @Override
        public Optional<OnboardingProfile> find(UUID userId) {
            if (failing.contains(userId)) {
                throw new IllegalStateException("onboarding unavailable");
            }
            return real.find(userId);
        }
    }

    interface Step {

        /** Runs against the listener; a non-null outcome ends the round there. */
        LlmChatOutcome run(LlmChatListener listener) throws InterruptedException;
    }

    record Script(List<Step> steps, LlmChatOutcome outcome) {
    }

    static final class StubChatClient implements LlmChatClient {

        private final Queue<Script> scripts = new ConcurrentLinkedQueue<>();
        final List<LlmChatRequest> requests = new CopyOnWriteArrayList<>();

        void reset() {
            scripts.clear();
            requests.clear();
        }

        /** The next round streams the steps in order, then ends with {@code outcome}. */
        void script(LlmChatOutcome outcome, Step... steps) {
            scripts.add(new Script(List.of(steps), outcome));
        }

        static LlmChatOutcome finished() {
            return new LlmChatOutcome.Finished("stub-model", 12, 7, List.of());
        }

        static LlmChatOutcome failed() {
            return new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM);
        }

        static Step text(String chunk) {
            return listener -> {
                listener.onText(chunk);
                return listener.cancelled() ? new LlmChatOutcome.Cancelled() : null;
            };
        }

        static Step signal(CountDownLatch latch) {
            return listener -> {
                latch.countDown();
                return null;
            };
        }

        /** Blocks until the gate opens, ending as cancelled the moment the listener says so. */
        static Step hold(CountDownLatch gate) {
            return listener -> {
                while (!gate.await(20, TimeUnit.MILLISECONDS)) {
                    if (listener.cancelled()) {
                        return new LlmChatOutcome.Cancelled();
                    }
                }
                return null;
            };
        }

        @Override
        public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
            requests.add(request);
            Script script = scripts.poll();
            if (script == null) {
                listener.onText("ok");
                return finished();
            }
            try {
                for (Step step : script.steps()) {
                    LlmChatOutcome ended = step.run(listener);
                    if (ended != null) {
                        return ended;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new LlmChatOutcome.Cancelled();
            }
            return script.outcome();
        }
    }

    record Delta(UUID conversationId, UUID messageId, int offset, String text) {
    }

    record Update(UUID conversationId, UUID messageId) {
    }

    static final class RecordingEvents implements ChatEvents {

        private final ChatEvents delegate;
        private final List<Delta> deltas = new CopyOnWriteArrayList<>();
        private final List<Update> updates = new CopyOnWriteArrayList<>();

        RecordingEvents(ChatEvents delegate) {
            this.delegate = delegate;
        }

        void reset() {
            deltas.clear();
            updates.clear();
        }

        List<Delta> deltasOf(UUID messageId) {
            return new ArrayList<>(deltas.stream().filter(d -> d.messageId().equals(messageId)).toList());
        }

        long updatesOf(UUID messageId) {
            return updates.stream().filter(u -> u.messageId().equals(messageId)).count();
        }

        @Override
        public void delta(UUID conversationId, UUID messageId, int offset, String text) {
            deltas.add(new Delta(conversationId, messageId, offset, text));
            delegate.delta(conversationId, messageId, offset, text);
        }

        @Override
        public void updated(UUID conversationId, UUID messageId) {
            updates.add(new Update(conversationId, messageId));
            delegate.updated(conversationId, messageId);
        }
    }
}

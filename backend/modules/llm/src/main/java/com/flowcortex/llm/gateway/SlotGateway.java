package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.api.LlmVideo;
import com.flowcortex.llm.ark.ArkFileDeadline;
import com.flowcortex.llm.ark.ArkFileFailure;
import com.flowcortex.llm.ark.ArkFiles;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.gateway.AttemptResult.Unparsed;
import com.flowcortex.llm.gateway.ChainPolicy.Mode;
import com.flowcortex.llm.gateway.ChainPolicy.Verdict;
import com.flowcortex.llm.gateway.ModelPort.JsonAttempt;
import com.flowcortex.llm.gateway.SlotChainResolver.Resolution;
import com.flowcortex.llm.gemini.GeminiSchemaCompat;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.observation.Observation;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link LlmSlots} over one {@link ModelPort} per vendor: walks a slot's models, less those the registry
 * switched off, the vendor has no key for, the call cannot use or the cooldown holds back, as
 * {@link ChainPolicy} says, one request per attempt. An interrupt ends the call with an
 * {@link IllegalStateException} before the policy is asked, so an interrupted attempt never becomes a
 * move to the next model.
 *
 * <p>A request's deadline shortens every attempt to the time left ({@link AttemptBudget}) and ends the call
 * with {@code TIMEOUT} when nothing more fits. A request's video goes to the Ark models only, inline up to
 * {@value #INLINE_VIDEO_LIMIT} bytes and through the Files API above it.
 */
public final class SlotGateway implements LlmSlots {

    /** The largest video sent inside the request; a larger one is uploaded first. */
    static final int INLINE_VIDEO_LIMIT = 45_000_000;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Runs an attempt that has a deadline, so that the deadline can interrupt it, with the caller's context. */
    private static final ExecutorService DEADLINE_THREADS = ContextExecutorService.wrap(
            Executors.newVirtualThreadPerTaskExecutor(), ContextSnapshotFactory.builder().build());

    private static final int UNAUTHORIZED = 401;

    private static final int FORBIDDEN = 403;

    private static final int NOT_FOUND = 404;

    /** Waits between attempts; tests replace it so they do not sleep. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration wait) throws InterruptedException;
    }

    private record Chained<T>(T result, Kind failure) {
    }

    private record Candidates(List<String> models, Kind failure) {
    }

    /** One call's clock: the deadline its caller set, if any, and when the call started. */
    private record Call(Duration deadline, long startedNanos) {

        Duration elapsed() {
            return Duration.ofNanos(System.nanoTime() - startedNanos);
        }

        /** What an Ark file request may take; empty when the call has no deadline. */
        Supplier<Optional<Duration>> timeLeft() {
            return () -> deadline == null ? Optional.empty()
                    : Optional.of(AttemptBudget.timeLeft(deadline, elapsed()).orElse(Duration.ZERO));
        }
    }

    /** What one request came to, and whether this gateway cut it short at the deadline. */
    private record Sent<T>(AttemptResult<T> result, boolean cut, boolean fullAttempt) {

        static <T> Sent<T> of(AttemptResult<T> result) {
            return new Sent<>(result, false, false);
        }
    }

    /** What one model of the chain holds across its attempts: its uploaded video and how the walk must go on. */
    private static final class ModelState {
        String fileId;
        Instant expireAt;
        /** The model cannot serve this call whatever the retries, so the chain moves on at once. */
        boolean moveOn;
        /** The time ran out inside a step that is not a request; the call ends. */
        boolean stop;
        /** The call ends by interrupt or deadline, so the uploaded file is recorded and not deleted here. */
        boolean abandon;
    }

    /** What a call carries across the models it walks. */
    private static final class Progress {
        Kind last = Kind.UPSTREAM;
        boolean quotaRemembered;
    }

    private interface Sender<T> {

        /** Work before the timed request that can fail the attempt itself; {@code null} when it went well. */
        default AttemptResult<T> prepare(String model, ModelState state, Call call) {
            return null;
        }

        AttemptResult<T> send(String model, ModelState state);

        default AttemptResult<T> sendReask(String model, ModelState state, Unparsed previous) {
            throw new UnsupportedOperationException("This call has no re-ask");
        }
    }

    private final GeminiSlotProperties slots;

    private final Map<ModelVendor, ModelPort> ports;

    private final Sleeper sleeper;

    private final SlotTelemetry telemetry;

    private final Function<Collection<String>, Map<String, Boolean>> activity;

    private final CooldownGate cooldown;

    private final ArkFiles files;

    /** Gemini only: no cooldown and no Ark file service. */
    public SlotGateway(GeminiSlotProperties slots, ModelPort gemini, Sleeper sleeper, SlotTelemetry telemetry,
            Function<Collection<String>, Map<String, Boolean>> activity) {
        this(slots, Map.of(ModelVendor.GEMINI, gemini), sleeper, telemetry, activity, null, null);
    }

    /**
     * @param ports the port of each vendor; a vendor with none has its models left out of every chain
     * @param activity the registry's active flag by model id, for the ids that have an entry
     * @param cooldown the shared cooldown, or {@code null} for none
     * @param files the Ark file service for videos above the inline limit, or {@code null} for none
     */
    public SlotGateway(GeminiSlotProperties slots, Map<ModelVendor, ModelPort> ports, Sleeper sleeper,
            SlotTelemetry telemetry, Function<Collection<String>, Map<String, Boolean>> activity,
            CooldownGate cooldown, ArkFiles files) {
        this.slots = slots;
        this.ports = Map.copyOf(ports);
        this.sleeper = sleeper;
        this.telemetry = telemetry;
        this.activity = activity;
        this.cooldown = cooldown;
        this.files = files;
    }

    @Override
    public LlmJsonResult generateJson(LlmSlotRequest request) {
        String slotName = request.slot();
        Slot slot = slots.slot(slotName);
        JsonNode schema = checkedSchema(request.responseSchemaJson());
        Call call = new Call(request.deadline(), System.nanoTime());
        Candidates candidates = candidates(slotName, slot, Mode.JSON, request.video() != null,
                !request.images().isEmpty());
        if (candidates.failure() != null) {
            return new LlmJsonResult.Failed(candidates.failure());
        }
        List<String> models = chain(slotName, candidates.models());
        Set<String> cooling = cooldown != null && models.size() > 1 ? cooldown.coolingAmong(models) : Set.of();
        Chained<LlmJsonResult> chained = run(call, slotName, slot, Mode.JSON, models, cooling,
                new JsonSender(slotName, slot, request, schema));
        return chained.result() != null ? chained.result() : new LlmJsonResult.Failed(chained.failure());
    }

    @Override
    public LlmSpeechResult speak(String slotName, String text, String voice) {
        Slot slot = slots.slot(slotName);
        if (text == null || text.isBlank() || voice == null || voice.isBlank()) {
            throw new IllegalArgumentException("text and voice must not be blank");
        }
        Candidates candidates = candidates(slotName, slot, Mode.SPEECH, false, false);
        if (candidates.failure() != null) {
            return new LlmSpeechResult.Failed(candidates.failure());
        }
        Sender<LlmSpeechResult> sender = (model, state) -> portOf(model).sendSpeech(slotName, model, text, voice);
        Chained<LlmSpeechResult> chained = run(new Call(null, System.nanoTime()), slotName, slot, Mode.SPEECH,
                chain(slotName, candidates.models()), Set.of(), sender);
        return chained.result() != null ? chained.result() : new LlmSpeechResult.Failed(chained.failure());
    }

    @Override
    public Duration jsonWorstCase(String slot) {
        return slots.slot(slot).jsonWorstCase();
    }

    @Override
    public Duration speechWorstCase(String slot) {
        return slots.slot(slot).speechWorstCase();
    }

    @Override
    public boolean canServe(String slot) {
        return servable(slot, Mode.JSON);
    }

    @Override
    public boolean canSpeak(String slot) {
        return servable(slot, Mode.SPEECH);
    }

    /** Whether the slot lists a model that passes the same capability and key filter {@code candidates} applies. */
    private boolean servable(String slotName, Mode mode) {
        return slots.slot(slotName).models().stream()
                .anyMatch(model -> reads(model, mode, false, false) && keyed(model));
    }

    /**
     * Whether the model's vendor reads the call: speech only a speaking vendor, images only Gemini, JSON never the TTS
     * service, a video only Ark, other input all.
     */
    private static boolean reads(String model, Mode mode, boolean hasVideo, boolean hasImages) {
        ModelVendor vendor = ModelVendor.of(model);
        if (mode == Mode.SPEECH) {
            return vendor.speaks();
        }
        if (hasImages) {
            return vendor == ModelVendor.GEMINI;
        }
        return vendor != ModelVendor.TTS && (!hasVideo || vendor == ModelVendor.ARK);
    }

    /** Whether the model's vendor has a port with a key (or, for Ollama, a base URL). */
    private boolean keyed(String model) {
        ModelPort port = portOf(model);
        return port != null && port.keyed();
    }

    private ModelPort portOf(String model) {
        return ports.get(ModelVendor.of(model));
    }

    /**
     * The slot's models this call can use: those whose vendor reads the call's input and has a key. A model
     * left out for its input is logged as {@code input_unsupported}; with none left the call fails
     * {@code REJECTED}, as it does when every fitting model lacks its key.
     */
    private Candidates candidates(String slotName, Slot slot, Mode mode, boolean hasVideo, boolean hasImages) {
        List<String> fitting = new ArrayList<>();
        for (String model : slot.models()) {
            if (reads(model, mode, hasVideo, hasImages)) {
                fitting.add(model);
            } else {
                telemetry.record(slotName, model, 1, "input_unsupported", 0, 0, "");
            }
        }
        if (fitting.isEmpty()) {
            return new Candidates(List.of(), Kind.REJECTED);
        }
        List<String> keyed = fitting.stream().filter(this::keyed).toList();
        if (keyed.isEmpty()) {
            telemetry.record(slotName, fitting.getFirst(), 1, "config_error", 0, 0, " reason=missing_api_key");
            return new Candidates(List.of(), Kind.REJECTED);
        }
        return new Candidates(keyed, null);
    }

    /** The registry's say over {@code models}, counted and, when it cannot be had, warned about. */
    private List<String> chain(String slotName, List<String> models) {
        Resolution resolution = SlotChainResolver.resolve(models, () -> activity.apply(models));
        resolution.skipped().forEach(model -> telemetry.skipped(slotName, model));
        if (resolution.degradedReason() != null) {
            telemetry.degraded(slotName, resolution.degradedReason());
        }
        return resolution.models();
    }

    private <T> Chained<T> run(Call call, String slotName, Slot slot, Mode mode, List<String> models,
            Set<String> cooling, Sender<T> sender) {
        Progress progress = new Progress();
        for (int index = 0; index < models.size(); index++) {
            String model = models.get(index);
            if (index < models.size() - 1 && cooling.contains(model)) {
                telemetry.cooldownSkipped(slotName, model);
                continue;
            }
            ModelState state = new ModelState();
            try {
                Chained<T> ended = walkModel(call, slotName, slot, mode, index, model, sender, state, progress);
                if (ended != null) {
                    return ended;
                }
            } finally {
                releaseFile(call, state);
            }
        }
        return new Chained<>(null, ChainPolicy.finalKind(progress.last, progress.quotaRemembered));
    }

    /** Walks one model's attempts; {@code null} means the chain goes on to the next model. */
    private <T> Chained<T> walkModel(Call call, String slotName, Slot slot, Mode mode, int index, String model,
            Sender<T> sender, ModelState state, Progress progress) {
        int attempts = ChainPolicy.attemptsFor(mode, index, slot.attempts());
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (AttemptBudget.attempt(slot.callTimeout(), call.deadline(), call.elapsed()).isEmpty()) {
                return deadlineEnd(slotName, model, state);
            }
            Observation observation = telemetry.start(slotName, model, attempt);
            long started = System.nanoTime();
            Sent<T> sent;
            boolean requested = false;
            try (Observation.Scope ignored = observation.openScope()) {
                AttemptResult<T> prepared = sender.prepare(model, state, call);
                Optional<Duration> budget = prepared != null ? Optional.empty()
                        : AttemptBudget.attempt(slot.callTimeout(), call.deadline(), call.elapsed());
                if (prepared != null) {
                    sent = Sent.of(prepared);
                } else if (budget.isEmpty()) {
                    state.stop = true;
                    sent = Sent.of(AttemptResult.failed(Kind.TIMEOUT, 0, "timeout", " reason=deadline", false));
                } else {
                    requested = true;
                    sent = guarded(call, budget.get(), slot.callTimeout(), () -> sender.send(model, state));
                }
            }
            AttemptResult<T> result = sent.result();
            telemetry.finish(observation, slotName, model, attempt, result.outcome(), result.status(), started,
                    result.detail());
            if (result.interrupted()) {
                state.abandon = true;
                throw interrupted(model, null);
            }
            Kind failure = result.failure();
            if (failure == null) {
                return new Chained<>(result.result(), null);
            }
            if (state.stop) {
                state.abandon = true;
                return new Chained<>(null, Kind.TIMEOUT);
            }
            progress.last = failure;
            progress.quotaRemembered |= failure == Kind.QUOTA_EXCEEDED;
            if (requested && mode == Mode.JSON && cooldown != null && modelFault(sent)) {
                cooldown.recordFailure(model, ModelVendor.of(model), failure.name().toLowerCase(Locale.ROOT));
            }
            // A cut-off answer is not asked for again: the same question would be cut off at the same length.
            if (failure == Kind.UNUSABLE && result.unparsed() != null && result.unparsed().endedNormally()
                    && slot.reask()) {
                return reask(call, slotName, slot, model, attempt, sender, state, result.unparsed());
            }
            Verdict verdict = state.moveOn ? Verdict.NEXT_MODEL : ChainPolicy.next(mode, attempt, attempts, failure);
            if (verdict == Verdict.STOP) {
                return new Chained<>(null, ChainPolicy.finalKind(failure, progress.quotaRemembered));
            }
            if (verdict == Verdict.NEXT_MODEL) {
                return null;
            }
            Duration wait = slot.retryWaits().get(attempt - 1);
            if (!AttemptBudget.waitFits(wait, call.deadline(), call.elapsed())) {
                return deadlineEnd(slotName, model, state);
            }
            pause(wait, model, state);
        }
        return null;
    }

    /**
     * One more request to the model that answered with text that is not JSON. Whatever it comes to ends the
     * call: a usable answer is returned, a refused or cut request is a {@code TIMEOUT}, anything else is
     * {@code UNUSABLE}, and the fallback models get nothing.
     */
    private <T> Chained<T> reask(Call call, String slotName, Slot slot, String model, int attempt, Sender<T> sender,
            ModelState state, Unparsed previous) {
        Optional<Duration> budget = AttemptBudget.attempt(slot.callTimeout(), call.deadline(), call.elapsed());
        if (budget.isEmpty()) {
            return deadlineEnd(slotName, model, state);
        }
        Observation observation = telemetry.start(slotName, model, attempt);
        long started = System.nanoTime();
        Sent<T> sent;
        try (Observation.Scope ignored = observation.openScope()) {
            sent = guarded(call, budget.get(), slot.callTimeout(), () -> sender.sendReask(model, state, previous));
        }
        AttemptResult<T> result = sent.result();
        telemetry.finish(observation, slotName, model, attempt, result.outcome(), result.status(), started,
                result.detail() + " reask=true");
        if (result.interrupted()) {
            state.abandon = true;
            throw interrupted(model, null);
        }
        if (result.failure() == null) {
            return new Chained<>(result.result(), null);
        }
        if (sent.cut()) {
            state.abandon = true;
            return new Chained<>(null, Kind.TIMEOUT);
        }
        return new Chained<>(null, Kind.UNUSABLE);
    }

    /** The call ends because no request or wait fits in what is left of its deadline. */
    private <T> Chained<T> deadlineEnd(String slotName, String model, ModelState state) {
        state.abandon = true;
        telemetry.deadlineReached(slotName, model);
        return new Chained<>(null, Kind.TIMEOUT);
    }

    /**
     * Whether a failed attempt says something about the model, so that the cooldown counts it. A request the
     * provider refused counts only when it refused the key or did not know the model; a cut this gateway made
     * counts only when the model had its whole call timeout.
     */
    private static boolean modelFault(Sent<?> sent) {
        AttemptResult<?> result = sent.result();
        return switch (result.failure()) {
            case TIMEOUT -> !sent.cut() || sent.fullAttempt();
            case UPSTREAM, UNREACHABLE, QUOTA_EXCEEDED -> true;
            case REJECTED -> result.status() == UNAUTHORIZED || result.status() == FORBIDDEN
                    || result.status() == NOT_FOUND;
            case UNUSABLE -> false;
        };
    }

    /**
     * Runs the request as it is when the call has no deadline. With one, runs it on its own thread for at
     * most {@code budget}, then interrupts it: a cut this gateway made is a {@code TIMEOUT} and no abort,
     * since the calling thread is not the one interrupted.
     */
    private <T> Sent<T> guarded(Call call, Duration budget, Duration callTimeout, Supplier<AttemptResult<T>> request) {
        if (call.deadline() == null) {
            return Sent.of(request.get());
        }
        Future<AttemptResult<T>> future = DEADLINE_THREADS.submit(request::get);
        try {
            return Sent.of(future.get(budget.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException ex) {
            future.cancel(true);
            return new Sent<>(AttemptResult.failed(Kind.TIMEOUT, 0, "timeout", " reason=deadline", false), true,
                    AttemptBudget.fullAttempt(budget, callTimeout));
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return Sent.of(AttemptResult.failed(Kind.UPSTREAM, 0, "interrupted", "", true));
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (ex.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("A model request failed", ex.getCause());
        }
    }

    /** Leaves a model: its video file is deleted at once, or recorded for the sweep when the call is ending. */
    private void releaseFile(Call call, ModelState state) {
        if (state.fileId == null) {
            return;
        }
        if (state.abandon || Thread.currentThread().isInterrupted()) {
            files.record(state.fileId, state.expireAt);
        } else {
            files.deleteOrRecord(state.fileId, state.expireAt, call.timeLeft());
        }
    }

    private void pause(Duration wait, String model, ModelState state) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            state.abandon = true;
            throw interrupted(model, ex);
        }
    }

    /** The backend is stopping the call, not the provider failing it, so this carries no provider code. */
    private static IllegalStateException interrupted(String model, InterruptedException cause) {
        return new IllegalStateException("Interrupted while calling " + model, cause);
    }

    /** The parsed schema, or {@code null} for none; a schema Gemini would answer with a 400 is refused here. */
    private static JsonNode checkedSchema(String responseSchemaJson) {
        if (responseSchemaJson == null) {
            return null;
        }
        JsonNode schema;
        try {
            schema = JSON.readTree(responseSchemaJson);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("responseSchemaJson is not valid JSON", ex);
        }
        List<String> violations = GeminiSchemaCompat.violations(schema);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("responseSchemaJson would be refused by Gemini: "
                    + String.join("; ", violations));
        }
        return schema;
    }

    /** A JSON call: uploads a large video once per Ark model, repairs answers and asks again when the slot says so. */
    private final class JsonSender implements Sender<LlmJsonResult> {

        private final String slotName;

        private final Slot slot;

        private final LlmSlotRequest request;

        private final JsonNode schema;

        JsonSender(String slotName, Slot slot, LlmSlotRequest request, JsonNode schema) {
            this.slotName = slotName;
            this.slot = slot;
            this.request = request;
            this.schema = schema;
        }

        @Override
        public AttemptResult<LlmJsonResult> prepare(String model, ModelState state, Call call) {
            LlmVideo video = request.video();
            if (video == null || state.fileId != null || ModelVendor.of(model) != ModelVendor.ARK
                    || video.bytes().length <= INLINE_VIDEO_LIMIT) {
                return null;
            }
            try {
                state.fileId = files.uploadAndWait(video.bytes(), video.mimeType(), model, video.fps(),
                        call.timeLeft());
                state.expireAt = Instant.now().plus(ArkFiles.RETENTION);
                return null;
            } catch (ArkFileFailure ex) {
                state.moveOn = true;
                return AttemptResult.failed(Kind.UPSTREAM, 0, "upstream", " error=file_upload", false);
            } catch (ArkFileDeadline ex) {
                state.stop = true;
                return AttemptResult.failed(Kind.TIMEOUT, 0, "timeout", " reason=deadline", false);
            } catch (IllegalStateException ex) {
                // Ark files records the file itself when the thread is interrupted; the interrupt flag stays set.
                return AttemptResult.failed(Kind.UPSTREAM, 0, "interrupted", "", true);
            }
        }

        @Override
        public AttemptResult<LlmJsonResult> send(String model, ModelState state) {
            return repaired(model, portOf(model).sendJson(
                    new JsonAttempt(slotName, model, request, schema, slot, state.fileId)));
        }

        @Override
        public AttemptResult<LlmJsonResult> sendReask(String model, ModelState state, Unparsed previous) {
            LlmSlotRequest asked = new LlmSlotRequest(slotName, request.systemInstruction(),
                    reaskPrompt(request.userText(), previous.text()), request.responseSchemaJson(),
                    request.temperature(), request.deadline(), request.video(), request.images());
            AttemptResult<LlmJsonResult> second = repaired(model, portOf(model).sendJson(
                    new JsonAttempt(slotName, model, asked, schema, slot, state.fileId)));
            if (second.result() instanceof LlmJsonResult.Answered answered) {
                LlmJsonResult summed = new LlmJsonResult.Answered(answered.json(), answered.model(),
                        answered.inputTokens() + previous.inputTokens(),
                        answered.outputTokens() + previous.outputTokens());
                return AttemptResult.read(summed, null, second.status(), second.outcome(), second.detail());
            }
            return second;
        }

        /** An answer that was text is made JSON by the local repair when a tier can; otherwise it stays unusable. */
        private AttemptResult<LlmJsonResult> repaired(String model, AttemptResult<LlmJsonResult> sent) {
            Unparsed unparsed = sent.unparsed();
            if (unparsed == null) {
                return sent;
            }
            return JsonAnswerRepair.repair(unparsed.text(), unparsed.endedNormally()).map(fixed -> {
                String tier = fixed.tier().name().toLowerCase(Locale.ROOT);
                telemetry.repaired(slotName, model, tier);
                return AttemptResult.<LlmJsonResult>read(
                        new LlmJsonResult.Answered(fixed.json(), unparsed.model(), unparsed.inputTokens(),
                                unparsed.outputTokens()),
                        null, sent.status(), "answered", " input_tokens=" + unparsed.inputTokens()
                                + " output_tokens=" + unparsed.outputTokens() + " repaired=" + tier);
            }).orElse(sent);
        }
    }

    /** The question again, with the problem and the answer that was refused. */
    private static String reaskPrompt(String original, String previousAnswer) {
        return original + "\n\n---\nYour previous answer could not be read as JSON, so it was rejected."
                + "\nPrevious answer:\n" + previousAnswer
                + "\n\nAnswer the request above again. Reply with the JSON only: no code fence, no comment,"
                + " no text before or after it, every key and string in double quotes.";
    }
}

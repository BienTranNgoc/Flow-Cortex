package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.application.provider.DubSlots;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * {@code tts} — voices every non-empty reviewed line, in segment order, in one request with the
 * run's voice, and stores {@value #VOICE_FILE} plus {@value #MANIFEST} listing the lines voiced.
 *
 * <p>A line the member did not change that would take longer than the configured multiple of its
 * slot is first reworded shorter — one translation request for all such lines; a line the member
 * changed, and every line of a sales run, is voiced as approved. The manifest records the text actually voiced;
 * the step's output repeats the reworded lines, because the manifest expires.
 */
@Component
class TtsStepExecutor implements StepExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(TtsStepExecutor.class);
    static final String TYPE = "tts";
    static final String VOICE_FILE = "voice.wav";
    static final String MANIFEST = "voice-manifest.json";
    /** The speech model's inline tag between two lines; the llm module's TTS port splits long text at it. */
    private static final String PAUSE = LlmSlots.SPEECH_PAUSE;
    private static final Pattern INLINE_TAG = Pattern.compile("\\s*<[^<>]*>\\s*");
    /** Reading the input and storing both files, on top of the provider's worst case. */
    private static final Duration MARGIN = Duration.ofMinutes(1);

    private final ObjectMapper json = new ObjectMapper();
    private final LlmSlots llm;
    private final MediaJobs mediaJobs;
    private final DubProperties dub;

    TtsStepExecutor(LlmSlots llm, MediaJobs mediaJobs, DubProperties dub) {
        this.llm = llm;
        this.mediaJobs = mediaJobs;
        this.dub = dub;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    /** Above the shortening request and the voice request both making every call they may make. */
    @Override
    public Duration maxRuntime() {
        return llm.jsonWorstCase(DubSlots.TRANSLATE).plus(llm.speechWorstCase(DubSlots.SPEECH)).plus(MARGIN);
    }

    @Override
    public Pool pool() {
        return Pool.PROVIDER;
    }

    @Override
    public Duration queueTimeout(Duration lease) {
        return lease.plus(dub.pool().queueWait(maxRuntime()));
    }

    @Override
    public boolean available() {
        return dub.enabled() && llm.canSpeak(DubSlots.SPEECH);
    }

    @Override
    public String execute(StepContext context) {
        if (!available()) {
            throw DubSegments.dubDisabled();
        }
        List<DubSegments.Segment> segments = DubSegments.read(json, context.input());
        for (DubSegments.Segment segment : segments) {
            if (segment.vi() == null) {
                throw DubSegments.contractViolation("Segment " + segment.index() + " has no Vietnamese line");
            }
        }
        List<DubSegments.Segment> voiced = segments.stream()
                .map(segment -> new DubSegments.Segment(segment.index(), segment.startMs(), segment.endMs(),
                        segment.zh(), withoutTags(segment.vi()), segment.edited()))
                .filter(segment -> !segment.vi().isBlank())
                .sorted(Comparator.comparingInt(DubSegments.Segment::index))
                .toList();
        String voice = dub.voices().get(context.options().voice());
        if (voice == null) {
            throw DubSegments.contractViolation("The run's voice has no configured voice name");
        }
        Map<Integer, String> text = voiced.stream().collect(Collectors.toMap(DubSegments.Segment::index,
                DubSegments.Segment::vi, (a, b) -> a, LinkedHashMap::new));
        Map<Integer, String> reworded = context.options().sales() == null ? shortenOverruns(voiced) : Map.of();
        text.putAll(reworded);

        String model = null;
        if (!voiced.isEmpty()) {
            switch (llm.speak(DubSlots.SPEECH, String.join(PAUSE, text.values()), voice)) {
                case LlmSpeechResult.Spoken spoken -> {
                    model = spoken.model();
                    store(context, VOICE_FILE, "audio/wav", spoken.wav());
                }
                case LlmSpeechResult.Failed failed -> throw DubSegments.providerFailure(failed.kind());
            }
        }
        store(context, MANIFEST, "application/json", manifest(voice, model, voiced, text));
        return output(voiced.size(), reworded);
    }

    private String output(int voiced, Map<Integer, String> reworded) {
        ObjectNode output = json.createObjectNode().put("voiced", voiced);
        ArrayNode lines = output.putArray("reworded");
        reworded.forEach((index, vi) -> lines.addObject().put("index", index).put("vi", vi));
        return output.toString();
    }

    /**
     * Rewords, in one request, every unedited line expected to overrun its slot; keeps a line the answer did not
     * shorten. Returns the reworded lines only, by index.
     */
    private Map<Integer, String> shortenOverruns(List<DubSegments.Segment> voiced) {
        List<DubSegments.Segment> overruns = voiced.stream()
                .filter(segment -> !segment.edited())
                .filter(segment -> DubSegments.length(segment.vi()) / dub.charsPerSecond()
                        > dub.shortenAbove() * segment.slotMs() / 1000.0)
                .toList();
        if (overruns.isEmpty()) {
            return Map.of();
        }
        StringBuilder prompt = new StringBuilder("Reword each numbered Vietnamese line of a dubbed short video "
                + "shorter, keeping its meaning, so it can be spoken within the line's time. Answer with one entry "
                + "per line, with the same index. Each line must have at most the given number of characters.\n");
        for (DubSegments.Segment segment : overruns) {
            prompt.append('\n').append(segment.index()).append(" (max ")
                    .append(DubSegments.limit(dub.charsPerSecond(), segment)).append(" characters): ")
                    .append(segment.vi());
        }
        Map<Integer, String> answer = DubSegments.lines(json,
                llm.generateJson(DubSlots.TRANSLATE, prompt.toString(), DubSegments.LINES_SCHEMA));
        Map<Integer, String> reworded = new LinkedHashMap<>();
        for (DubSegments.Segment segment : overruns) {
            String shorter = answer == null || answer.get(segment.index()) == null ? null
                    : withoutTags(answer.get(segment.index()));
            if (shorter != null && !shorter.isBlank()
                    && DubSegments.length(shorter) < DubSegments.length(segment.vi())) {
                reworded.put(segment.index(), shorter);
            }
        }
        LOG.info("Overrunning lines reworded before voicing: {} of {}", reworded.size(), overruns.size());
        return reworded;
    }

    /** The speech model reads {@code <…>} as a delivery tag, so a line keeps none: only {@link #PAUSE} joins lines. */
    private static String withoutTags(String line) {
        return INLINE_TAG.matcher(line).replaceAll(" ").strip();
    }

    private byte[] manifest(String voice, String model, List<DubSegments.Segment> voiced, Map<Integer, String> text) {
        ObjectNode manifest = json.createObjectNode();
        manifest.put("voice", voice);
        manifest.put("model", model);
        ArrayNode segments = manifest.putArray("segments");
        for (DubSegments.Segment segment : voiced) {
            segments.addObject()
                    .put("index", segment.index())
                    .put("startMs", segment.startMs())
                    .put("endMs", segment.endMs())
                    .put("vi", text.get(segment.index()));
        }
        try {
            return json.writeValueAsString(manifest).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The voice manifest could not be serialized");
        }
    }

    private void store(StepContext context, String name, String mime, byte[] bytes) {
        try {
            context.store(mediaJobs, name, mime, bytes);
        } catch (MediaStoreUnavailableException e) {
            LOG.warn("Could not store {} for step {}", name, context.stepOrder(), e);
            throw new StepFailedException("store_unavailable", "Couldn't save the step's files");
        }
    }
}

package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.application.WorkflowMapper.StoredOutput;
import com.flowcortex.workflow.domain.WorkflowRun;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Recognises a run's input in what its last step left. It cannot prove that a result holds nothing private, so it only
 * backs up the owner's confirmation of the preview.
 */
@Component
class SampleInputGuard {

    /** An input value of at least this many characters may not appear inside the result. */
    static final int VALUE_MIN = 12;

    private static final int CHUNK = 64 * 1024;
    /** JSON inside JSON is escaped once more per level. */
    private static final int ESCAPE_LEVELS = 8;
    private static final Pattern JSON_ESCAPE = Pattern.compile("\\\\(?:u([0-9a-fA-F]{4})|([\"\\\\/bfnrt]))");
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}+");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final MediaJobs mediaJobs;

    SampleInputGuard(MediaJobs mediaJobs) {
        this.mediaJobs = mediaJobs;
    }

    /**
     * {@link #repeatsInput(String, String)} for what {@code run} was started with. Each answer of an input form is
     * compared on its own too, a file answer by its name: the run's input joins them with their labels, so a short
     * answer would never be equal to it.
     */
    static boolean repeatsInput(String text, WorkflowRun run) {
        Map<String, String> answers = InputAnswers.readValues(run.getInputValues());
        return repeatsInput(text, run.getInput())
                || answers != null && answers.values().stream().anyMatch(answer -> repeatsInput(text, answer));
    }

    /** Whether {@code text} is the input itself or contains one of its longer values, however either is written. */
    static boolean repeatsInput(String text, String input) {
        if (input == null || input.isBlank()) {
            return false;
        }
        String shown = canonical(text);
        return shown.equals(canonical(input)) || values(input).stream().map(SampleInputGuard::canonical)
                .anyMatch(value -> value.codePointCount(0, value.length()) >= VALUE_MIN && shown.contains(value));
    }

    /**
     * Whether one of {@code files} has the same content as a file the run was given. Reads the object store: call it
     * outside any transaction.
     *
     * @throws com.flowcortex.media.api.MediaStoreUnavailableException when a file cannot be opened
     * @throws IOException when a file cannot be read to the point where it differs
     */
    boolean repeatsInputFile(UUID runId, List<StoredOutput> files) throws IOException {
        if (files.isEmpty()) {
            return false;
        }
        List<MediaJobInput> given = mediaJobs.boundRunInputs(runId).stream().map(bound -> bound.input()).toList();
        for (MediaJobInput input : given) {
            for (StoredOutput file : files) {
                if (sameContent(input, file)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Stops at the first chunk that differs, so a large upload is read whole only when it is the same file. */
    private boolean sameContent(MediaJobInput input, StoredOutput file) throws IOException {
        try (InputStream given = mediaJobs.openDownloadable(input.bucket(), input.objectKey());
                InputStream shown = mediaJobs.openDownloadable(file.bucket(), file.objectKey())) {
            while (true) {
                byte[] left = given.readNBytes(CHUNK);
                byte[] right = shown.readNBytes(CHUNK);
                if (!Arrays.equals(left, right)) {
                    return false;
                }
                if (left.length < CHUNK) {
                    return true;
                }
            }
        }
    }

    /** The whole input and, when it is a JSON object or array, each value in it. */
    private static List<String> values(String input) {
        List<String> values = new ArrayList<>(List.of(input));
        try {
            JsonNode tree = JSON.readTree(input);
            if (tree != null && tree.isContainerNode()) {
                collect(tree, values);
            }
        } catch (JsonProcessingException e) {
            // Plain text has one value: itself.
            return values;
        }
        return values;
    }

    private static void collect(JsonNode node, List<String> values) {
        if (node.isValueNode()) {
            values.add(node.asText());
        }
        node.forEach(child -> collect(child, values));
    }

    private static String canonical(String text) {
        String plain = text;
        for (int level = 0; level < ESCAPE_LEVELS && plain.indexOf('\\') >= 0; level++) {
            plain = JSON_ESCAPE.matcher(plain).replaceAll(SampleInputGuard::unescaped);
        }
        plain = INVISIBLE.matcher(Normalizer.normalize(plain, Normalizer.Form.NFKC)).replaceAll("");
        return SPACE.matcher(plain.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }

    private static String unescaped(MatchResult escape) {
        if (escape.group(1) != null) {
            return Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(escape.group(1), 16)));
        }
        String letter = escape.group(2);
        return switch (letter) {
            case "b", "f", "n", "r", "t" -> " ";
            default -> Matcher.quoteReplacement(letter);
        };
    }
}

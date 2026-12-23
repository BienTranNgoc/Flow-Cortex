package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The approval of a segment review: the member may only change each line's {@code vi}. The approved
 * document is the task's own document with those lines put in, so everything else comes from the
 * server, and {@code edited} says whether the member changed that line in this review or an earlier
 * one, whatever the client sent.
 */
final class ReviewedSegments {

    /** How many times its limit a changed line may run before the approval is refused. */
    static final int LIMIT_FACTOR = 2;

    /** What identifies a line and may not change; {@code vi} is the member's and {@code edited} is computed. */
    private static final List<String> FIXED_FIELDS = List.of("index", "startMs", "endMs", "zh");

    private static final LocalizedMessage MISMATCH = new LocalizedMessage("reviewTask.segments.mismatch");
    private static final LocalizedMessage LINE_CHANGED = new LocalizedMessage("reviewTask.segments.lineChanged");
    private static final LocalizedMessage NOT_TEXT = new LocalizedMessage("reviewTask.segments.notText");

    private static final ObjectMapper MAPPER =
            new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final JsonNode document;
    private final List<DubSegments.Segment> segments;

    private ReviewedSegments(JsonNode document, List<DubSegments.Segment> segments) {
        this.document = document;
        this.segments = segments;
    }

    /**
     * The lines of {@code originalPayload}; empty when it is no segment list, holds no line, or has a
     * line without a valid index, time range, Chinese text or Vietnamese text.
     */
    static Optional<ReviewedSegments> of(String originalPayload) {
        try {
            List<DubSegments.Segment> segments = DubSegments.read(MAPPER, originalPayload);
            if (segments.isEmpty() || segments.stream().anyMatch(line -> line.zh() == null || line.vi() == null)) {
                return Optional.empty();
            }
            return Optional.of(new ReviewedSegments(MAPPER.readTree(originalPayload), segments));
        } catch (JsonProcessingException | StepFailedException e) {
            return Optional.empty();
        }
    }

    /** The lines in the document's order, each with its Chinese and Vietnamese text. */
    List<DubSegments.Segment> segments() {
        return segments;
    }

    /**
     * The task's own document, in its own shape, with the Vietnamese lines of {@code reviewedPayload}.
     *
     * @throws UnprocessableEntityException naming {@code segments}, {@code segments[i]} or {@code
     *     segments[i].vi} (list positions) for the first offence
     */
    String approved(String reviewedPayload, double charsPerSecond) {
        JsonNode reviewed = lines(parse(reviewedPayload));
        if (!reviewed.isArray() || reviewed.size() != segments.size()) {
            throw refused("segments", MISMATCH);
        }
        JsonNode result = document.deepCopy();
        JsonNode kept = lines(result);
        for (int i = 0; i < segments.size(); i++) {
            ObjectNode own = (ObjectNode) kept.get(i);
            JsonNode sent = reviewed.get(i);
            if (!FIXED_FIELDS.stream().allMatch(field -> own.get(field).equals(sent.get(field)))) {
                throw refused("segments[" + i + "]", LINE_CHANGED);
            }
            if (!sent.path("vi").isTextual()) {
                throw refused("segments[" + i + "].vi", NOT_TEXT);
            }
            DubSegments.Segment segment = segments.get(i);
            String vi = DubSegments.composed(sent.get("vi").asText());
            boolean changed = !vi.equals(segment.vi());
            if (changed) {
                long most = (long) LIMIT_FACTOR * DubSegments.limit(charsPerSecond, segment);
                if (DubSegments.length(vi) > most) {
                    throw refused("segments[" + i + "].vi",
                            new LocalizedMessage("reviewTask.segments.tooLong", most));
                }
                own.put("vi", vi);
            }
            own.put("edited", changed || segment.edited());
        }
        try {
            return MAPPER.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The reviewed segments could not be written as JSON", e);
        }
    }

    private static JsonNode parse(String reviewedPayload) {
        try {
            return MAPPER.readTree(reviewedPayload);
        } catch (JsonProcessingException e) {
            throw refused("segments", MISMATCH);
        }
    }

    private static JsonNode lines(JsonNode root) {
        return root.isArray() ? root : root.path("segments");
    }

    private static UnprocessableEntityException refused(String field, LocalizedMessage reason) {
        return new UnprocessableEntityException(reason, null, Map.of(field, reason));
    }
}

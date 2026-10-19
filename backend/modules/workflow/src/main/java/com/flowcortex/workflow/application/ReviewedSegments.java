package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The approval of a segment review: the member may only change each line's {@code vi}. The
 * approved document is rebuilt from the task's own segments, so times and Chinese text come from
 * the server and {@code edited} says whether the member changed that line, whatever the client sent.
 */
final class ReviewedSegments {

    /** How many times its translation limit a reviewed line may run before the approval is refused. */
    private static final int LIMIT_FACTOR = 2;

    private ReviewedSegments() {
    }

    /** The segments of {@code originalPayload}, or {@code null} when the task is not a segment review. */
    static List<DubSegments.Segment> of(ObjectMapper json, String originalPayload) {
        try {
            return json.readTree(originalPayload).path("segments").isArray()
                    ? DubSegments.read(json, originalPayload)
                    : null;
        } catch (JsonProcessingException | IllegalArgumentException | StepFailedException e) {
            return null;
        }
    }

    /**
     * {@code reviewedPayload} checked against {@code original} and rebuilt as {@code {"segments":[…]}}.
     *
     * @throws InvalidReviewException naming {@code segments}, {@code segments[i]} or {@code segments[i].vi}
     *     (array positions) for the first offence
     */
    static String approved(ObjectMapper json, List<DubSegments.Segment> original, String reviewedPayload,
            double charsPerSecond) {
        List<DubSegments.Segment> reviewed;
        try {
            reviewed = DubSegments.read(json, reviewedPayload);
        } catch (StepFailedException e) {
            throw refused("segments", "The lines don't match this video's segments. Reload the page and try again.");
        }
        if (reviewed.size() != original.size()) {
            throw refused("segments", "The lines don't match this video's segments. Reload the page and try again.");
        }
        ObjectNode document = json.createObjectNode();
        ArrayNode list = document.putArray("segments");
        for (int i = 0; i < original.size(); i++) {
            DubSegments.Segment kept = original.get(i);
            DubSegments.Segment line = reviewed.get(i);
            if (line.index() != kept.index() || line.startMs() != kept.startMs() || line.endMs() != kept.endMs()
                    || !Objects.equals(line.zh(), kept.zh())) {
                throw refused("segments[" + i + "]",
                        "This line's time or Chinese text was changed. Reload the page and try again.");
            }
            if (line.vi() == null) {
                throw refused("segments[" + i + "].vi", "Enter the Vietnamese line, or leave it empty.");
            }
            int most = LIMIT_FACTOR * DubSegments.limit(charsPerSecond, kept);
            if (DubSegments.length(line.vi()) > most) {
                throw refused("segments[" + i + "].vi",
                        "This line is too long for its time. Keep it to " + most + " characters.");
            }
            list.addObject()
                    .put("index", kept.index())
                    .put("startMs", kept.startMs())
                    .put("endMs", kept.endMs())
                    .put("zh", kept.zh())
                    .put("vi", line.vi())
                    .put("edited", !line.vi().equals(kept.vi()));
        }
        try {
            return json.writeValueAsString(document);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The reviewed segments could not be serialized", e);
        }
    }

    private static InvalidReviewException refused(String field, String message) {
        return new InvalidReviewException(Map.of(field, message));
    }
}

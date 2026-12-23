package com.flowcortex.workflow.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A dub's lines, each counted once by who decided its words. {@code shortened} is {@code null} when the run did
 * not record whether the AI shortened lines after approval; such a run has no {@link Origin#SHORTENED} line.
 */
public record PassportLines(int total, int kept, int edited, Integer shortened, List<Line> lines) {

    /** Who decided a line's words. */
    public enum Origin {
        @JsonProperty("kept") KEPT,
        @JsonProperty("edited") EDITED,
        @JsonProperty("shortened") SHORTENED
    }

    /** {@code voiced} is the text spoken instead of {@code approved}, only on a shortened line. */
    public record Line(int index, long startMs, long endMs, String zh, String draft, String approved, String voiced,
            Origin origin) {
    }

    /**
     * Compares the {@code draft} and {@code approved} segment lists and adds what the voice step reworded. The
     * review's own {@code edited} flag is not used: it counts a trailing space as an edit.
     */
    static PassportLines of(ObjectMapper json, String draft, String approved, String voiceOutput, boolean sales) {
        Map<Integer, String> drafts = new HashMap<>();
        DubSegments.read(json, draft).forEach(segment -> drafts.put(segment.index(), segment.vi()));
        Map<Integer, String> reworded = reworded(json, voiceOutput, sales);

        List<Line> lines = new ArrayList<>();
        for (DubSegments.Segment segment : DubSegments.read(json, approved)) {
            String written = drafts.get(segment.index());
            if (written == null || segment.vi() == null) {
                throw new IllegalStateException("Line " + segment.index() + " has no draft or no approved text");
            }
            String voiced = null;
            Origin origin = Origin.KEPT;
            if (!segment.vi().strip().equals(written.strip())) {
                origin = Origin.EDITED;
            } else if (reworded != null && reworded.containsKey(segment.index())) {
                origin = Origin.SHORTENED;
                voiced = reworded.get(segment.index());
            }
            lines.add(new Line(segment.index(), segment.startMs(), segment.endMs(), segment.zh(), written,
                    segment.vi(), voiced, origin));
        }
        return new PassportLines(lines.size(), count(lines, Origin.KEPT), count(lines, Origin.EDITED),
                reworded == null ? null : count(lines, Origin.SHORTENED), List.copyOf(lines));
    }

    /** {@code null} when the step kept no record; a sales run never rewords, so there it means none. */
    private static Map<Integer, String> reworded(ObjectMapper json, String voiceOutput, boolean sales) {
        JsonNode recorded;
        try {
            recorded = json.readTree(voiceOutput).path("reworded");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The voice step's output is not JSON", e);
        }
        if (recorded.isMissingNode()) {
            return sales ? Map.of() : null;
        }
        Map<Integer, String> lines = DubSegments.lines(json, recorded.toString());
        if (lines == null) {
            throw new IllegalStateException("The voice step's reworded lines are not a list of lines");
        }
        return lines;
    }

    private static int count(List<Line> lines, Origin origin) {
        return (int) lines.stream().filter(line -> line.origin() == origin).count();
    }
}

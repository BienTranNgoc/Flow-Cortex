package com.flowcortex.workflow.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Which remembered wordings a transcript's lines call for. */
final class DubRuleMatch {

    private static final int MOST_PAIRS = 20;

    private DubRuleMatch() {
    }

    /**
     * The pairs of each line whose phrase the line contains, by line index; a line without one has no entry. A
     * phrase inside a longer one that also matches the line is left out. Of {@code newestFirst}, the first
     * {@value #MOST_PAIRS} that match any line are used.
     */
    static Map<Integer, List<WordingPair>> perLine(List<DubSegments.Segment> segments,
            List<WordingPair> newestFirst) {
        Map<Integer, List<WordingPair>> perLine = new LinkedHashMap<>();
        Set<WordingPair> matched = new HashSet<>();
        for (DubSegments.Segment segment : segments) {
            List<WordingPair> inLine = newestFirst.stream().filter(pair -> segment.zh().contains(pair.zh())).toList();
            List<WordingPair> longest = inLine.stream().filter(pair -> inLine.stream()
                    .noneMatch(other -> !other.zh().equals(pair.zh()) && other.zh().contains(pair.zh()))).toList();
            matched.addAll(longest);
            perLine.put(segment.index(), new ArrayList<>(longest));
        }
        List<WordingPair> used = newestFirst.stream().filter(matched::contains).limit(MOST_PAIRS).toList();
        perLine.values().forEach(pairs -> pairs.retainAll(used));
        perLine.values().removeIf(List::isEmpty);
        return perLine;
    }
}

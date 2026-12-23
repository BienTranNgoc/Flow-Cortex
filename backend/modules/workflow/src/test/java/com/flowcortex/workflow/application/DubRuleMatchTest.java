package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DubRuleMatchTest {

    private static final WordingPair FAMILY = new WordingPair("家人", "người nhà");
    private static final WordingPair EVERYONE = new WordingPair("家人们", "cả nhà ơi");

    private static DubSegments.Segment line(int index, String zh) {
        return new DubSegments.Segment(index, index * 1000L, index * 1000L + 900, zh, null, false);
    }

    @Test
    void aPhraseInsideALongerMatchingOneIsLeftOutOnThatLineOnly() {
        Map<Integer, List<WordingPair>> perLine = DubRuleMatch.perLine(
                List.of(line(1, "家人们看这个"), line(2, "我的家人"), line(3, "你好")), List.of(FAMILY, EVERYONE));

        assertThat(perLine).containsOnlyKeys(1, 2)
                .containsEntry(1, List.of(EVERYONE)).containsEntry(2, List.of(FAMILY));
    }

    @Test
    void onlyTheTwentyNewestMatchingPairsAreUsed() {
        List<WordingPair> newestFirst = new ArrayList<>();
        newestFirst.add(new WordingPair("再见", "hẹn gặp lại"));
        StringBuilder zh = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            String phrase = Character.toString(0x4E00 + 2 * i) + Character.toString(0x4E01 + 2 * i);
            newestFirst.add(new WordingPair(phrase, "cụm từ"));
            zh.append(phrase);
        }

        List<DubSegments.Segment> lines = List.of(line(1, zh.toString()), line(2, newestFirst.get(25).zh()));

        assertThat(DubRuleMatch.perLine(lines, newestFirst))
                .containsOnlyKeys(1).containsEntry(1, newestFirst.subList(1, 21));
    }
}

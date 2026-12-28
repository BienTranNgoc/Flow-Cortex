package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CaptionsTest {

    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    private List<Captions.Word> one(String words, int soundMs, double speedUp) {
        return Captions.of(List.of(new LineTrack.Placed(first, 1, speedUp)), Map.of(first, words),
                Map.of(first, soundMs), 60, FilmFrame.LANDSCAPE.captionWords());
    }

    @Test
    void anUprightFilmHoldsFiveWordsACaption() {
        List<Captions.Word> words = Captions.of(List.of(new LineTrack.Placed(first, 1, 1)),
                Map.of(first, "một hai ba bốn năm sáu"), Map.of(first, 3000), 60,
                FilmFrame.PORTRAIT.captionWords());

        assertThat(shown(words)).containsExactly("một hai ba", "bốn năm sáu");
    }

    /** The captions as shown, one string each. */
    private static List<String> shown(List<Captions.Word> words) {
        List<String> captions = new ArrayList<>();
        StringBuilder caption = new StringBuilder();
        for (Captions.Word word : words) {
            caption.append(caption.isEmpty() ? "" : " ").append(word.word());
            if (word.lineBreak()) {
                captions.add(caption.toString());
                caption.setLength(0);
            }
        }
        assertThat(caption).isEmpty();
        return captions;
    }

    @Test
    void everyWordHasAnEqualShareOfTheLine() {
        assertThat(one("Bà làm đèn", 1500, 1)).containsExactly(
                new Captions.Word("Bà", 1, 1.5, false),
                new Captions.Word("làm", 1.5, 2, false),
                new Captions.Word("đèn", 2, 2.5, true));
    }

    @Test
    void aLineReadFasterHasShorterTimes() {
        assertThat(one("Bà làm đèn", 1800, 1.2).getLast().end()).isEqualTo(2.5);
    }

    @Test
    void eightWordsAreTwoCaptionsOfFourAndSevenAreOne() {
        assertThat(shown(one("một hai ba bốn năm sáu bảy tám", 4000, 1)))
                .containsExactly("một hai ba bốn", "năm sáu bảy tám");
        assertThat(shown(one("một hai ba bốn năm sáu bảy", 4000, 1))).hasSize(1);
        assertThat(shown(one("a b c d e f g h i j k l m n o", 4000, 1)))
                .containsExactly("a b c d e", "f g h i j", "k l m n o");
    }

    private List<String> onTheStoryboard(String words) {
        return shown(Captions.of(List.of(new LineTrack.Placed(first, 1, 1)), Map.of(first, words),
                Map.of(first, 4000), 60, 8));
    }

    /** The same lines and parts as in {@code filmCaptions.test.ts}, whose page splits them itself. */
    @Test
    void aStoryboardOfEightWordsACaption() {
        assertThat(onTheStoryboard("w1 w2 w3 w4 w5 w6 w7 w8")).containsExactly("w1 w2 w3 w4 w5 w6 w7 w8");
        assertThat(onTheStoryboard("w1 w2 w3 w4 w5 w6 w7 w8 w9"))
                .containsExactly("w1 w2 w3 w4 w5", "w6 w7 w8 w9");
        assertThat(onTheStoryboard(
                "w1 w2 w3 w4 w5 w6 w7 w8 w9 w10 w11 w12 w13 w14 w15 w16 w17 w18 w19 w20"))
                .containsExactly("w1 w2 w3 w4 w5 w6 w7", "w8 w9 w10 w11 w12 w13 w14", "w15 w16 w17 w18 w19 w20");
        assertThat(onTheStoryboard("– a b ... c d ! e f g h i"))
                .containsExactly("– a b ... c d ! e", "f g h i");
        assertThat(onTheStoryboard("...")).containsExactly("...");
    }

    @Test
    void aSignStaysWithTheWordBeforeItAndOneAtTheStartWithTheWordAfter() {
        assertThat(one("– Trời ơi ... đẹp !", 3000, 1)).extracting(Captions.Word::word)
                .containsExactly("– Trời", "ơi ...", "đẹp !");
        assertThat(one("...", 1000, 1)).extracting(Captions.Word::word).containsExactly("...");
    }

    @Test
    void twoLinesNeverShareACaptionNorRunIntoEachOther() {
        List<Captions.Word> words = Captions.of(
                List.of(new LineTrack.Placed(first, 0.25, 1), new LineTrack.Placed(second, 1.25, 1)),
                Map.of(first, "Dạ vâng", second, "Trời tối"), Map.of(first, 2000, second, 1000), 60, 7);

        assertThat(shown(words)).containsExactly("Dạ vâng", "Trời tối");
        assertThat(words.get(1).end()).isEqualTo(1.25);
        assertThat(words.get(2).start()).isEqualTo(1.25);
    }

    @Test
    void nothingPassesTheEndOfTheFilm() {
        List<Captions.Word> words = Captions.of(
                List.of(new LineTrack.Placed(first, 3, 1), new LineTrack.Placed(second, 5.2, 1)),
                Map.of(first, "Dạ vâng", second, "Trời tối"), Map.of(first, 4000, second, 1000), 5, 7);

        assertThat(words).extracting(Captions.Word::word).containsExactly("Dạ", "vâng");
        assertThat(words.getLast().end()).isEqualTo(5);
    }
}

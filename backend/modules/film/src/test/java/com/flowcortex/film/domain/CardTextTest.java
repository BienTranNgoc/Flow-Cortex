package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Font;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CardTextTest {

    /** The table CLEANED of {@code worker/tests/test_caption_card.py}: change both together. */
    static String[][] cleaned() {
        return new String[][] {
            {"  Sáng\nhôm\tsau  ", "Sáng hôm sau"},
            {"Sáng\u2028hôm\u00a0sau", "Sáng hôm sau"},
            {"Sáng\u001fhôm\u0085sau", "Sáng hôm sau"},
            {"{\\an8}Sáng \\N sau}", "an8Sáng N sau"},
            {"Sáng 🌅 hôm sau 👨\u200d👩\u200d👧 ❤\ufe0f 👍🏽 1\ufe0f\u20e3", "Sáng hôm sau 1"},
            {"Sa\u0301ng", "Sáng"},
            {"Sá\u0007ng\u00ad h\u200bôm\ufeff", "Sáng hôm"},
            {"Trời 38°", "Trời 38°"},
        };
    }

    @ParameterizedTest
    @MethodSource("cleaned")
    void theTextIsWhatTheFilmWillShow(String typed, String shown) {
        assertThat(CardText.of(typed).text()).isEqualTo(shown);
    }

    /**
     * The bold face of the film's cards, which the worker ships as the same file, and the worker's table of widths: it
     * takes a character it does not find there for the widest one, and a long word of such ones fits no line.
     */
    @Test
    void theFontHasEveryCharacterACardMayShow() throws Exception {
        Font font;
        try (InputStream file = CardTextTest.class.getResourceAsStream("/fonts/be-vietnam-pro-700.ttf")) {
            font = Font.createFont(Font.TRUETYPE_FONT, file);
        }
        // A font that claims every character would prove nothing.
        assertThat(font.canDisplay('\u2016')).isFalse();

        List<Integer> allowed = IntStream.rangeClosed(0, Character.MAX_CODE_POINT)
                .filter(character -> ScriptRules.CARD_CHARACTERS.matcher(Character.toString(character)).matches())
                .boxed().toList();

        assertThat(allowed).hasSize(234);
        assertThat(allowed).allSatisfy(character -> assertThat(font.canDisplay(character))
                .as("U+%04X", character).isTrue());
        JsonNode measured = JsonMapper.shared()
                .readTree(Files.readString(Path.of(System.getProperty("flowcortex.glyph-advances"))))
                .path("fonts").path("Be Vietnam Pro:700").path("advances");
        assertThat(allowed).allSatisfy(character -> assertThat(measured.has(character.toString()))
                .as("U+%04X", character).isTrue());
    }

    @Test
    void everyVietnameseLetterMayBeShown() {
        String vowels = "aăâeêioôơuưy";
        String marks = "\u0300\u0301\u0303\u0309\u0323";
        for (char vowel : (vowels + vowels.toUpperCase()).toCharArray()) {
            for (char mark : marks.toCharArray()) {
                CardText card = CardText.of("Đ đ " + vowel + vowel + mark);

                assertThat(card.broken()).isEmpty();
                assertThat(card.text()).isEqualTo(
                        Normalizer.normalize("Đ đ " + vowel + vowel + mark, Normalizer.Form.NFC));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nửa đêm, nước sông dâng cao.", "“Ba năm sau” – 1975", "1", " Nửa đêm\n"})
    void aFewPlainWordsAreTaken(String typed) {
        assertThat(CardText.of(typed).broken()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "'🌅', word",
        "'{}\\', word",
        "'...', word",
        "'', word",
        "'Sông ‖ núi', plain punctuation",
        "'Nửa đêm 日本', plain punctuation",
        "'Zoë', plain punctuation",
    })
    void aTextTheFilmCannotShowIsRefused(String typed, String rule) {
        assertThat(CardText.of(typed).broken()).singleElement().asString().contains(rule);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r", "\u0085", "\u2028", "\u2029", "\\n", "\\N"})
    void aBreakBetweenWordsIsRefused(String lineBreak) {
        assertThat(CardText.of("Nửa đêm" + lineBreak + "nước dâng").broken())
                .singleElement().asString().contains("line break");
    }

    @Test
    void theLengthIsCountedOnWhatIsShown() {
        String sixty = "ế".repeat(60);

        assertThat(CardText.of(" " + Normalizer.normalize(sixty, Normalizer.Form.NFD) + " 🌅{}").broken()).isEmpty();
        assertThat(CardText.of(sixty + "ế").broken()).singleElement().asString().contains("1 to 60");
    }
}

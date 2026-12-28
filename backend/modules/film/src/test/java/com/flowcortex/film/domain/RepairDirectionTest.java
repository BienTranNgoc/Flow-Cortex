package com.flowcortex.film.domain;

import static com.flowcortex.film.domain.SceneCheck.Finding.DRAWN_TEXT;
import static com.flowcortex.film.domain.SceneCheck.Finding.EXTRA_PEOPLE;
import static com.flowcortex.film.domain.SceneCheck.Finding.NO_PICTURE;
import static com.flowcortex.film.domain.SceneCheck.Finding.PANELS_OR_CUT;
import static com.flowcortex.film.domain.SceneCheck.Finding.PHOTOREAL_PERSON;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.SceneCheck.Finding;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RepairDirectionTest {

    private static final List<Finding> ALL = List.of(EXTRA_PEOPLE, PANELS_OR_CUT, PHOTOREAL_PERSON, DRAWN_TEXT);
    /** What may be wrong with a clip, in both languages: a clip model draws what it is told of. */
    private static final List<String> DEFECTS = List.of("thừa", "thêm", "người", "chữ", "số", "cắt", "chia", "ô",
            "chụp", "thật", "lỗi", "không", "đừng", "extra", "more", "stranger", "text", "letters", "words", "cut",
            "split", "panel", "panels", "photo", "photoreal", "real", "no", "not", "without", "never");
    private static final String PLAIN = "Các bề mặt trong cảnh để trơn.";

    private final Films film = new Films().finished();

    /** The film with this cast in its first scene and these words in its line. */
    private Film.Content content(List<String> names, String words) {
        Film.Content content = film.content();
        List<Film.Cast> cast = IntStream.range(0, names.size()).mapToObj(i -> new Film.Cast(UUID.randomUUID(),
                i + 1, "c" + i, names.get(i), "A look", "v1")).toList();
        Film.Scene first = new Film.Scene(film.first.id(), 1, film.yard.id(), 5, "night", "summary", "picture",
                "motion", cast.stream().map(Film.Cast::id).toList());
        return new Film.Content(content.film(), cast, content.places(), List.of(first),
                List.of(new Film.Line(UUID.randomUUID(), first.id(), 1, null, words, "")), content.takes());
    }

    private String direction(List<String> names, String words, String note, Finding... findings) {
        FilmTake clip = film.with(film.clip(film.first), new FilmTake.With(null, null, note), false, null);
        return RepairDirection.of(content(names, words), clip, List.of(findings));
    }

    private String after(String note, Finding... findings) {
        return direction(List.of("Na"), "Trời tối.", note, findings);
    }

    @Test
    void eachFindingHasOneSentenceInTheLanguageOfTheLines() {
        assertThat(direction(List.of("Na", "Bà", "Tí"), "Trời tối.", null, EXTRA_PEOPLE))
                .isEqualTo("Trong cảnh chỉ có Na, Bà và Tí, đúng như hình mở đầu, từ đầu đến cuối.");
        assertThat(after(null, PANELS_OR_CUT))
                .isEqualTo("Một cú máy liền mạch, một khung hình đầy, cùng một nơi.");
        assertThat(after(null, PHOTOREAL_PERSON, DRAWN_TEXT))
                .isEqualTo("Mọi nhân vật giữ nét vẽ của hình mở đầu. " + PLAIN);

        assertThat(direction(List.of("Ann", "Bob"), "It is dark.", null, EXTRA_PEOPLE, PANELS_OR_CUT))
                .isEqualTo("Only Ann and Bob in the scene, as in the opening picture, from beginning to end. "
                        + "One continuous shot, one full frame, the same place throughout.");
        assertThat(direction(List.of("Ann"), "It is dark.", null, PHOTOREAL_PERSON, DRAWN_TEXT))
                .isEqualTo("Every character keeps the drawn look of the opening picture. "
                        + "All surfaces in the scene stay plain.");
    }

    @Test
    void aClipWithoutAPictureHasNoSentence() {
        assertThat(after(null, NO_PICTURE)).isNull();
        assertThat(after("Máy lùi chậm")).isNull();
    }

    @Test
    void aSceneWithoutACastNamesItsPlace() {
        assertThat(direction(List.of(), "Trời tối.", null, EXTRA_PEOPLE))
                .isEqualTo("Trong cảnh chỉ có nơi chốn của hình mở đầu, từ đầu đến cuối.");
    }

    @Test
    void noCombinationNamesADefectPassesTheLimitOrIsChangedByTheCheckOfATypedNote() {
        List<List<String>> casts = List.of(List.of(), List.of("Na"), List.of("Na", "Bà"),
                IntStream.range(0, 6).mapToObj(i -> "Nguyễn " + "ấ".repeat(73)).toList(),
                List.of("Na [mặc áo đỏ]", "[mặc áo đỏ]"));
        for (String words : List.of("Trời tối.", "It is dark.")) {
            for (List<String> cast : casts) {
                for (int bits = 1; bits < 16; bits++) {
                    int given = bits;
                    Finding[] findings = IntStream.range(0, 4).filter(i -> (given & 1 << i) != 0).mapToObj(ALL::get)
                            .toArray(Finding[]::new);

                    String direction = direction(cast, words, null, findings);

                    assertThat(direction.codePointCount(0, direction.length())).isLessThanOrEqualTo(300);
                    assertThat(ScriptCheck.typed(direction, 300)).isEqualTo(direction);
                    assertThat(Arrays.asList(direction.toLowerCase().split("[\\s,.]+")))
                            .doesNotContainAnyElementsOf(DEFECTS);
                }
            }
        }
    }

    @Test
    void namesThatDoNotFitAreCounted() {
        List<String> six = IntStream.range(0, 6).mapToObj(i -> "n".repeat(80)).toList();

        assertThat(direction(six, "Trời tối.", null, EXTRA_PEOPLE))
                .isEqualTo("Trong cảnh chỉ có 6 nhân vật của hình mở đầu, từ đầu đến cuối.");
        assertThat(direction(six, "It is dark.", null, EXTRA_PEOPLE)).isEqualTo(
                "Only the 6 characters of the opening picture in the scene, from beginning to end.");
        assertThat(direction(List.of("[Na]"), "It is dark.", null, EXTRA_PEOPLE)).isEqualTo(
                "Only the one character of the opening picture in the scene, from beginning to end.");
    }

    @Test
    void theMembersOwnDirectionStaysWhenBothFitAndNothingIsSaidTwice() {
        assertThat(after("Máy lùi chậm", DRAWN_TEXT)).isEqualTo("Máy lùi chậm. " + PLAIN);
        assertThat(after("Máy lùi chậm!", DRAWN_TEXT)).isEqualTo("Máy lùi chậm! " + PLAIN);
        assertThat(after("Máy lùi chậm. " + PLAIN, DRAWN_TEXT)).isEqualTo("Máy lùi chậm. " + PLAIN);
        assertThat(after("Máy lùi chậm. " + PLAIN, DRAWN_TEXT, PANELS_OR_CUT)).isEqualTo(
                "Máy lùi chậm. " + PLAIN + " Một cú máy liền mạch, một khung hình đầy, cùng một nơi.");

        int room = 300 - PLAIN.length() - 2;
        assertThat(after("n".repeat(room), DRAWN_TEXT)).isEqualTo("n".repeat(room) + ". " + PLAIN);
        assertThat(after("n".repeat(room + 1), DRAWN_TEXT)).isEqualTo(PLAIN);
    }
}

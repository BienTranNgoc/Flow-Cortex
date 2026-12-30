package com.flowcortex.film.domain;

import static com.flowcortex.film.domain.LineCheck.Language.EN;
import static com.flowcortex.film.domain.LineCheck.Language.VI;
import static com.flowcortex.film.domain.LineCheck.State.BAD;
import static com.flowcortex.film.domain.LineCheck.State.GOOD;
import static com.flowcortex.film.domain.LineCheck.State.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LineCheckTest {

    /** None twice; some are number words as well. */
    private static final List<String> WORDS = List.of("bà", "làm", "đèn", "cho", "cháu", "ngoài", "sân", "trời",
            "tối", "gió", "thổi", "mây", "trăng", "sáng", "quá", "nhé", "về", "nhà", "ngủ", "đi", "không", "ba",
            "năm");

    private static LineCheck.State vi(String written, String heard) {
        return LineCheck.of(written, heard, VI).state();
    }

    private static LineCheck.State en(String written, String heard) {
        return LineCheck.of(written, heard, EN).state();
    }

    @ParameterizedTest(name = "{0} / {1}")
    @CsvSource(delimiter = '|', textBlock = """
            Bà làm đèn cho cháu đây.       | bà làm đèn cho cháu đây                    | GOOD
            Bà làm đèn cho cháu đây.       | Bà làm đèn cho cháu đấy                    | GOOD
            Bà làm đèn cho cháu đây.       | Bà làm đèn cho cháu đây nhé                | GOOD
            Bà làm đèn cho cháu đây.       | Bà làm đèn cho cháu                        | GOOD
            Bà làm đèn cho cháu đây.       | Bà làm đèn cho cháu đây nhé con            | BAD
            Bà làm đèn cho cháu đây.       | Làm đèn cho cháu                           | BAD
            Bà làm đèn cho cháu đây.       | Bà làm đèn cho cháu đây. Bà làm đèn cho cháu đây. | BAD
            Bà làm đèn cho cháu đây.       | bà                                         | UNKNOWN
            Bà làm đèn cho cháu đây.       | Hẹn gặp lại các bạn trong những video tiếp | UNKNOWN
            Đi thôi!                       | đi thôi                                    | GOOD
            Đi thôi!                       | đi                                         | UNKNOWN
            Đi thôi!                       | đi thôi nào em ơi                          | UNKNOWN
            Không!                         | không                                      | GOOD
            Giảm 20% hôm nay thôi.         | giảm hai mươi phần trăm hôm nay thôi       | GOOD
            Bây giờ là 3 giờ 15 rồi.       | Bây giờ là ba giờ mười lăm rồi             | GOOD
            Hẹn nhau lúc 10h nhé con.      | Hẹn nhau lúc mười giờ nhé con              | GOOD
            Bát phở này 5.000 đồng thôi.   | Bát phở này năm nghìn đồng thôi            | GOOD
            Con cá nặng 2,5 cân cơ à.      | Con cá nặng hai phẩy năm cân cơ à          | GOOD
            Cái áo này hai triệu rưỡi đấy. | Cái áo này 2 triệu rưỡi đấy                | GOOD
            Ngày xưa có một bà cụ.         | Ngày xưa có 1 bà cụ                        | GOOD
            Ba mươi hai bạn đi học.        | 32 bạn đi học                              | GOOD
            21h30 rồi!                     | hai mươi mốt giờ ba mươi rồi               | GOOD
            Không, ba không đi.            | Ba đi                                      | BAD
            Một, hai, ba, dô!              | Ba dô                                      | BAD
            Không, ba không đi lúc 3 giờ.  | Ba đi lúc ba giờ                           | BAD
            """)
    void aVietnameseLineIsJudgedByItsWords(String written, String heard, LineCheck.State expected) {
        assertThat(vi(written, heard)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} / {1}")
    @CsvSource(delimiter = '|', textBlock = """
            She is twenty-three today.     | She is 23 today                            | GOOD
            He came 1st in the race.       | He came first in the race                  | GOOD
            Take 50% of the cake.          | take fifty percent of the cake             | GOOD
            It costs two point five coins. | It costs 2.5 coins                         | GOOD
            One, two, three, go home!      | Three go home                              | BAD
            We light the lantern tonight.  | We light the lantern tonight thank you     | BAD
            We light the lantern tonight.  | light the lantern                          | BAD
            """)
    void anEnglishLineIsJudgedByItsWords(String written, String heard, LineCheck.State expected) {
        assertThat(en(written, heard)).isEqualTo(expected);
    }

    @Test
    void aShortenedFormIsNoDifference() {
        assertThat(en("I'm waiting for you at home.", "i am waiting for you at home")).isEqualTo(GOOD);
        assertThat(en("I\u2019m waiting for you at home.", "I'm waiting for you at home")).isEqualTo(GOOD);
    }

    @Test
    void theFormOfAnAccentIsNoDifference() {
        String line = "Hoà ơi, thuỷ triều đang lên, về đi con.";

        assertThat(LineCheck.of(line, "hòa ơi thủy triều đang lên về đi con", VI))
                .isEqualTo(new LineCheck(GOOD, 0, 0));
        assertThat(LineCheck.of(line, Normalizer.normalize(line, Normalizer.Form.NFD), VI))
                .isEqualTo(new LineCheck(GOOD, 0, 0));
    }

    @Test
    void aNameHeardAsTwoSyllablesIsNoDifference() {
        assertThat(LineCheck.of("Elsa ơi, về nhà với mẹ đi con.", "En sa ơi về nhà với mẹ đi con", VI))
                .isEqualTo(new LineCheck(GOOD, 0, 0));
    }

    @Test
    void aSignBetweenTwoWordsWithoutASpaceSplitsThem() {
        assertThat(LineCheck.of("Đèn,trăng…sao-mưa!", "đèn trăng", VI)).isEqualTo(new LineCheck(BAD, 0, 2));
    }

    @Test
    void anotherWordInThePlaceOfOneIsNotCounted() {
        assertThat(LineCheck.of("Bà làm đèn cho cháu đây.", "bà làm góc cho cháu đây", VI))
                .isEqualTo(new LineCheck(GOOD, 0, 0));
    }

    @Test
    void laughterHeardShorterByTwoIsBadAndByOneIsNot() {
        assertThat(vi("Ha ha ha ha, vui quá bà ơi!", "Ha ha vui quá bà ơi")).isEqualTo(BAD);
        assertThat(vi("Ha ha ha, vui quá bà ơi!", "Ha ha vui quá bà ơi")).isEqualTo(GOOD);
    }

    @Test
    void whatCannotBeComparedIsNeverGood() {
        assertThat(vi("Bà làm đèn cho cháu đây.", "")).isEqualTo(UNKNOWN);
        assertThat(vi("Bà làm đèn cho cháu đây.", " ... ♪ ")).isEqualTo(UNKNOWN);
        assertThat(vi("…!", "xin chào các bạn")).isEqualTo(UNKNOWN);
        assertThat(vi("", "")).isEqualTo(UNKNOWN);
    }

    @Test
    void theWordsAddedAndLeftOutAreCounted() {
        assertThat(LineCheck.of("Bà làm đèn cho cháu đây.", "Thì bà làm đèn cho", VI))
                .isEqualTo(new LineCheck(BAD, 1, 2));
    }

    @Test
    void anyTextIsGoodAgainstItselfAndNeverWithTwoForeignWordsMoreOrTwoWordsLess() {
        Random random = new Random(8);
        for (int round = 0; round < 300; round++) {
            List<String> all = new ArrayList<>(WORDS);
            Collections.shuffle(all, random);
            List<String> text = all.subList(0, 1 + random.nextInt(all.size()));
            String written = String.join(" ", text);
            assertThat(vi(written, written)).as(written).isEqualTo(GOOD);

            List<String> more = new ArrayList<>(text);
            more.addAll(random.nextInt(text.size() + 1), List.of("xuyên", "góc"));
            assertThat(vi(written, String.join(" ", more))).as("%s / %s", written, more).isNotEqualTo(GOOD);

            if (text.size() > 1) {
                List<String> fewer = new ArrayList<>(text);
                int at = random.nextInt(text.size() - 1);
                fewer.subList(at, at + 2).clear();
                assertThat(vi(written, String.join(" ", fewer))).as("%s / %s", written, fewer).isNotEqualTo(GOOD);
            }
        }
    }

    @Test
    void aLineOfFullLengthIsJudgedToo() {
        String longest = "đèn trời ".repeat(26).strip();

        assertThat(vi(longest, longest)).isEqualTo(GOOD);
        assertThat(vi(longest, longest + " nhé con")).isEqualTo(BAD);
    }

    @Test
    void oneVietnameseLineMakesTheFilmVietnamese() {
        assertThat(LineCheck.Language.of(List.of("Go home.", "Đi thôi."))).isEqualTo(VI);
        assertThat(LineCheck.Language.of(List.of(Normalizer.normalize("Trời tối.", Normalizer.Form.NFD))))
                .isEqualTo(VI);
        assertThat(LineCheck.Language.of(List.of("Go home.", "A café.", ""))).isEqualTo(EN);
    }
}

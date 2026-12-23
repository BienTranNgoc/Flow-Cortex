package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.application.DubRuleCheck.Edit;
import com.flowcortex.workflow.application.DubRuleCheck.Refusal;
import java.text.Normalizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DubRuleCheckTest {

    private static final String ZH = "家人们";
    private static final Edit EDIT = new Edit(1, "家人们看这个", "Gia nhân, xem này", "Cả nhà ơi, xem này");

    private static Refusal refusal(String zh, String vi) {
        return DubRuleCheck.refusal(DubRuleCheck.normalized(zh, vi));
    }

    private static boolean comesFrom(String zh, String vi, Edit edit, RunOptions.Sales sales) {
        return DubRuleCheck.comesFrom(DubRuleCheck.normalized(zh, vi), edit, sales);
    }

    private static boolean approvedAs(String approved, String vi) {
        return comesFrom(ZH, vi, new Edit(1, "家人们", "Gia nhân", approved), null);
    }

    @Test
    void aPairIsStoredComposedWithSingleBlanksAndALowerCaseStart() {
        String decomposed = Normalizer.normalize("  Cả \t nhà\n ơi ", Normalizer.Form.NFD);

        assertThat(DubRuleCheck.normalized(" 家人们 ", decomposed)).isEqualTo(new WordingPair(ZH, "cả nhà ơi"));
        assertThat(DubRuleCheck.normalized(ZH, "\u0000Đẹp\u0000lắm")).isEqualTo(new WordingPair(ZH, "đẹp lắm"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"家", "一二三四五六七八九十一二三", "hello", "家人 们", "家人们!", "家a"})
    void aPhraseThatIsNotTwoToTwelveChineseCharactersIsRefused(String zh) {
        assertThat(refusal(zh, "cả nhà ơi")).isEqualTo(Refusal.LENGTH);
    }

    @Test
    void lengthsAreCountedInCharactersAtBothEnds() {
        assertThat(refusal("三十", "nhiều lắm")).isNull();
        assertThat(refusal("一二三四五六七八九十一二", "a")).isNull();
        assertThat(refusal(ZH, Normalizer.normalize("ệ".repeat(40), Normalizer.Form.NFD))).isNull();
        assertThat(refusal(ZH, "ệ".repeat(41))).isEqualTo(Refusal.LENGTH);
        assertThat(refusal(ZH, " \u0000 ")).isEqualTo(Refusal.LENGTH);
        assertThat(refusal(ZH, "...")).isEqualTo(Refusal.LENGTH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"199k", "199 nghìn", "giảm 50%", "rẻ hơn $", "chín mươi", "hai người", "tháng NĂM",
        "một triệu rưỡi", "vài đồng", "mấy tệ", "trăm đô", "giá vnđ", "nồi Sunhouse", "chị Hà ơi", "TV đẹp",
        "Sunhouse", "nửa giá", "vài chục cái", "thứ tư tới", "Chủ nhật này", "đang giảm sâu", "sale lớn",
        "khuyến mãi lớn", "miễn phí ship", "freeship nhé", "tặng quà"})
    void aPriceNumberOrNameIsRefused(String vi) {
        assertThat(refusal(ZH, vi)).isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(refusal(ZH, Normalizer.normalize(vi, Normalizer.Form.NFD))).isEqualTo(Refusal.NOT_ALLOWED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cả nhà ơi", "bạn bè", "đông vui", "Mọi người ơi", "hài lòng", "tỉnh táo", "đồi núi"})
    void aWordThatOnlyContainsANumberWordIsAllowed(String vi) {
        assertThat(refusal(ZH, vi)).isNull();
    }

    @Test
    void theWordingOfTheEditIsAcceptedInAnyWritingOfItsMarks() {
        Edit decomposed = new Edit(1, EDIT.zh(), Normalizer.normalize(EDIT.draft(), Normalizer.Form.NFD),
                Normalizer.normalize(EDIT.approved(), Normalizer.Form.NFD));

        assertThat(comesFrom(ZH, "cả nhà ơi", EDIT, null)).isTrue();
        assertThat(comesFrom(ZH, "cả nhà ơi", decomposed, null)).isTrue();
    }

    @Test
    void bothSidesMustOccurInTheLineAsWholeWords() {
        assertThat(comesFrom("朋友们", "cả nhà ơi", EDIT, null)).isFalse();
        assertThat(comesFrom(ZH, "mọi người ơi", EDIT, null)).isFalse();
        assertThat(comesFrom(ZH, "cả nh", EDIT, null)).isFalse();
    }

    @Test
    void aCapitalIsAcceptedOnlyWhereASentenceStarts() {
        assertThat(approvedAs("Xem này! Cả nhà ơi", "cả nhà ơi")).isTrue();
        assertThat(approvedAs("\"Cả nhà ơi\"", "cả nhà ơi")).isTrue();
        assertThat(approvedAs("Mua nồi Sunhouse nhé", "sunhouse")).isFalse();
        assertThat(approvedAs("Mua nồi Sunhouse nhé", "nồi sunhouse")).isFalse();
        assertThat(approvedAs("Mua Sunhouse, sunhouse tốt", "sunhouse")).isTrue();
    }

    @Test
    void aLineOnlyMadeShorterBringsNoNewWord() {
        Edit shorter = new Edit(1, "煮得很快", "Nấu rất là nhanh", "Nấu nhanh");

        assertThat(comesFrom("很快", "nấu nhanh", shorter, null)).isFalse();
    }

    @Test
    void aWordingThatContainsOrIsPartOfTheProductOrOfferIsRefused() {
        Edit edit = new Edit(1, "这个小风扇送礼物", "Cái này", "Chiếc quạt mini này tặng kèm quà xinh");
        RunOptions.Sales sales = new RunOptions.Sales("Quạt Mini", 199_000L, "Tặng kèm quà");

        assertThat(comesFrom("风扇", "chiếc quạt mini", edit, null)).isTrue();
        assertThat(comesFrom("风扇", "chiếc quạt mini", edit, sales)).isFalse();
        assertThat(comesFrom("风扇", "quạt", edit, sales)).isFalse();
        assertThat(comesFrom("礼物", "tặng kèm quà xinh", edit, sales)).isFalse();
        assertThat(comesFrom("礼物", "quà xinh", edit, sales)).isTrue();
        assertThat(comesFrom("礼物", "quà xinh", edit, new RunOptions.Sales(null, 199_000L, null))).isTrue();
    }

    @Test
    void aWordingWithANameFromTheProductIsRefused() {
        Edit edit = new Edit(1, "这个锅", "Cái này", "Sunhouse này tốt");

        assertThat(comesFrom("这个锅", "Sunhouse này", edit, null)).isTrue();
        assertThat(comesFrom("这个锅", "Sunhouse này", edit,
                new RunOptions.Sales("Nồi chiên Sunhouse", null, null))).isFalse();
    }
}
